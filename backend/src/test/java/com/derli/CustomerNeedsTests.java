package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.derli.security.AppUser;
import com.derli.security.AppUserRepository;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * İlk müşteride (fotokopi firması) tespit edilen ihtiyaçlar, 20 Aralık 2026: firma grubu, müşteri şubeleri ve yetkili kişiler, edinme şekli,
 * cihazın nereden olduğu, servisin faturasız kapatılması (KDV'siz borç), fatura iptalinde tahsilatın işe taşınması, tahsilat kaydı,
 * para iadesi, hesap ekstresi, tevkifat kodları ve KDV oran listesi.
 */
@SpringBootTest(properties = {"derli.admin-password=test-sifre-1"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class CustomerNeedsTests {
    private static final AtomicInteger SEQ = new AtomicInteger(500);
    @Autowired MockMvc mvc;
    @Autowired AppUserRepository users;
    @Autowired JdbcClient jdbc;
    private int n;

    @BeforeEach
    void setUp() {
        n = SEQ.incrementAndGet();
        if (users.findByUsername("teknik").isEmpty()) {
            AppUser u = new AppUser();
            u.setUsername("teknik");
            u.setFullName("Teknik Usta");
            u.setPasswordHash("x");
            u.setRole(AppUser.Role.USER);
                u.setAccessRoleId(TestRoles.id(jdbc, "Saha"));
            users.save(u);
        }
    }

    @Test
    void firmaGrubuSubeVeYetkiliKisi() throws Exception {
        // Grup ilk firmada adı yazılarak açılır, ikinci firmada aynı ad aynı gruba bağlanır (büyük küçük harf ve Türkçe karakter fark etmez)
        String first = ok(post("/api/customers"), customerJson("Yılmaz Ofis " + n, ",\"firmGroupName\":\"Yılmaz Grubu " + n + "\""));
        long group = num(first, "$.firmGroupId");
        long c1 = num(first, "$.id");
        String second = ok(post("/api/customers"), customerJson("Yılmaz Kırtasiye " + n, ",\"firmGroupName\":\"  yilmaz grubu " + n + "\""));
        assertThat(num(second, "$.firmGroupId")).isEqualTo(group);
        assertThat(JsonPath.<List<Integer>>read(ok(get("/api/customers/groups"), null), "$[?(@.id==" + group + ")].count")).containsExactly(2);
        ok(put("/api/customers/groups/" + group), "{\"name\":\"Yılmaz Holding " + n + "\"}");
        assertThat(JsonPath.<String>read(ok(get("/api/customers/" + c1), null), "$.firmGroupName")).isEqualTo("Yılmaz Holding " + n);

        // Şube ayrı müşteri değildir: aynı firmanın başka adresi
        ok(post("/api/customers/" + c1 + "/sites"), "{\"name\":\"Ankara şubesi\",\"address\":\"Kızılay\",\"city\":\"Ankara\",\"payAccount\":\"TR11 0001\",\"active\":true}");
        ok(post("/api/customers/" + c1 + "/sites"), "{\"name\":\"İstanbul şubesi\",\"city\":\"İstanbul\",\"active\":true}");
        String sites = ok(get("/api/customers/" + c1 + "/sites"), null);
        long ankara = ((Number) JsonPath.<List<Object>>read(sites, "$[?(@.name=='Ankara şubesi')].id").get(0)).longValue();
        long istanbul = ((Number) JsonPath.<List<Object>>read(sites, "$[?(@.name=='İstanbul şubesi')].id").get(0)).longValue();
        ok(post("/api/customers/" + c1 + "/contacts"), "{\"name\":\"Ayşe Hanım\",\"role\":\"Muhasebe\",\"phone\":\"0312 000 00 00\",\"siteId\":" + ankara + "}");
        assertThat(JsonPath.<List<String>>read(ok(get("/api/customers/" + c1 + "/contacts"), null), "$[*].siteName")).containsExactly("Ankara şubesi");
        long c2 = num(second, "$.id");
        assertThat(send(post("/api/customers/" + c2 + "/contacts"), "{\"name\":\"Yanlış\",\"siteId\":" + ankara + "}").getStatus()).as("başka firmanın şubesi seçilemez").isEqualTo(422);

        // Cihaz şubeye bağlanır; servis kaydı şubeyi cihazdan alır, teknisyen o adresi görür
        long device = num(ok(post("/api/devices"), deviceJson(c1, "A", ",\"siteId\":" + ankara)), "$.id");
        assertThat(send(post("/api/devices"), deviceJson(c2, "X", ",\"siteId\":" + ankara)).getStatus()).isEqualTo(422);
        long ticket = ticket(c1, device);
        String detail = ok(get("/api/tickets/" + ticket), null);
        assertThat(JsonPath.<String>read(detail, "$.siteName")).isEqualTo("Ankara şubesi");
        assertThat(JsonPath.<String>read(detail, "$.customerAddress")).isEqualTo("Kızılay, Ankara");

        // Şubenin açık borcu belgelerinden hesaplanır: Ankara'nın faturasız servisi 900, İstanbul'un faturasız satışı 400
        ok(put("/api/tickets/" + ticket + "/billing"), "{\"laborCovered\":false,\"partsCovered\":false,\"laborRate\":750,\"laborFee\":900}");
        complete(ticket);
        ok(post("/api/tickets/" + ticket + "/close-unbilled"), null);
        ok(post("/api/sales"), "{\"customerId\":" + c1 + ",\"quote\":false,\"moveStock\":false,\"done\":true,\"siteId\":" + istanbul + ",\"lines\":[{\"description\":\"Toner\",\"qty\":1,\"unitPrice\":400,\"vatRate\":20}]}");
        sites = ok(get("/api/customers/" + c1 + "/sites"), null);
        assertThat(JsonPath.<List<Number>>read(sites, "$[?(@.id==" + ankara + ")].open").get(0).doubleValue()).isEqualTo(900);
        assertThat(JsonPath.<List<Number>>read(sites, "$[?(@.id==" + istanbul + ")].open").get(0).doubleValue()).isEqualTo(400);
        assertThat(balance(c1)).as("şubelerin toplamı firmanın bakiyesidir").isEqualTo(1300);
        // Servis kaydına bağlı tahsilat yalnızca o şubenin borcunu kapatır
        pay(c1, 500, ",\"linkKind\":\"TICKET\",\"linkId\":" + ticket);
        sites = ok(get("/api/customers/" + c1 + "/sites"), null);
        assertThat(JsonPath.<List<Number>>read(sites, "$[?(@.id==" + ankara + ")].open").get(0).doubleValue()).isEqualTo(400);
        assertThat(JsonPath.<List<Number>>read(sites, "$[?(@.id==" + istanbul + ")].open").get(0).doubleValue()).isEqualTo(400);

        // Şube ekstresi: yalnızca o şubenin belgeleri ve o belgelere bağlı tahsilatlar
        String ankaraStatement = ok(get("/api/customers/" + c1 + "/statement?open=true&site=" + ankara), null);
        assertThat(JsonPath.<List<Object>>read(ankaraStatement, "$.rows")).hasSize(2);
        assertThat(JsonPath.<Number>read(ankaraStatement, "$.closing").doubleValue()).isEqualTo(400);
        assertThat(JsonPath.<List<String>>read(ankaraStatement, "$.open[*].kind")).containsExactly("Servis");
        String istanbulStatement = ok(get("/api/customers/" + c1 + "/statement?open=true&site=" + istanbul), null);
        assertThat(JsonPath.<List<Object>>read(istanbulStatement, "$.rows")).hasSize(1);
        assertThat(JsonPath.<Number>read(istanbulStatement, "$.closing").doubleValue()).isEqualTo(400);
        assertThat(send(get("/api/mail/pdf/CUSTOMER/" + c1 + "?site=" + ankara), null).getContentAsByteArray()).startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));

        // Fatura şubeyi işten devralır ve gösterir
        long sale = num(ok(post("/api/sales"), "{\"customerId\":" + c1 + ",\"quote\":false,\"moveStock\":false,\"siteId\":" + istanbul + ",\"lines\":[{\"description\":\"Kurulum\",\"qty\":1,\"unitPrice\":100,\"vatRate\":20}]}"), "$.sale.id");
        long invoice = num(ok(post("/api/sales/" + sale + "/invoice"), null), "$.invoiceId");
        assertThat(JsonPath.<String>read(ok(get("/api/invoices/" + invoice), null), "$.siteName")).isEqualTo("İstanbul şubesi");

        // Grup ekstresi: her firma ayrı bölüm, cariler karışmaz
        String groupStatement = ok(get("/api/customers/groups/" + group + "/statement?open=true"), null);
        assertThat(JsonPath.<List<Object>>read(groupStatement, "$")).hasSize(2);
        assertThat(JsonPath.<List<Number>>read(groupStatement, "$[?(@.customerId==" + c1 + ")].statement.closing").get(0).doubleValue()).isEqualTo(800);
        assertThat(JsonPath.<List<Number>>read(groupStatement, "$[?(@.customerId==" + c2 + ")].statement.closing").get(0).doubleValue()).isZero();
        assertThat(send(get("/api/mail/pdf/GROUP/" + group + "?open=true"), null).getContentAsByteArray()).as("grup ekstresi PDF'e çevrilir").startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));

        assertThat(send(delete("/api/customers/" + c1 + "/sites/" + ankara), null).getStatus()).as("cihazı olan şube silinmez").isEqualTo(422);
        // Grup silinince firmalar durur, yalnızca gruptan çıkar
        ok(delete("/api/customers/groups/" + group), null);
        assertThat(JsonPath.<Object>read(ok(get("/api/customers/" + c1), null), "$.firmGroupId")).isNull();
    }

    @Test
    void edinmeSekliNeyiSoracaginiBelirler() throws Exception {
        long referral = definition("Referans"), place = definition("Konum"), field = definition("Saha satışı");
        long person = jdbc.sql("insert into person (name) values (:n) returning id").param("n", "Satışçı " + n).query(Long.class).single();
        long old = num(ok(post("/api/customers"), customerJson("Eski Müşteri " + n, "")), "$.id");

        // Referans: mevcut müşteri seçilir ya da ad yazılır
        String byCustomer = ok(post("/api/customers"), customerJson("Referanslı " + n, ",\"sourceId\":" + referral + ",\"referrerId\":" + old + ",\"wonById\":" + person));
        assertThat(JsonPath.<String>read(byCustomer, "$.referrerName")).isEqualTo("Eski Müşteri " + n);
        assertThat(JsonPath.<Object>read(byCustomer, "$.wonById")).as("referansta personel sorulmaz, saklanmaz").isNull();
        String byName = ok(post("/api/customers"), customerJson("Tanıdık Getirdi " + n, ",\"sourceId\":" + referral + ",\"referrerName\":\"Komşu Esnaf " + n + "\""));
        assertThat(JsonPath.<String>read(byName, "$.referrerName")).isEqualTo("Komşu Esnaf " + n);
        assertThat(JsonPath.<List<String>>read(ok(get("/api/customers/referrers"), null), "$")).contains("Komşu Esnaf " + n);

        // Saha satışı: müşteriyi kazandıran personel
        String byStaff = ok(post("/api/customers"), customerJson("Kapıdan Kazanılan " + n, ",\"sourceId\":" + field + ",\"wonById\":" + person + ",\"referrerName\":\"olmamalı\""));
        assertThat(JsonPath.<String>read(byStaff, "$.wonByName")).isEqualTo("Satışçı " + n);
        assertThat(JsonPath.<Object>read(byStaff, "$.referrerName")).isNull();

        // Konum: ek bilgi sorulmaz
        String byPlace = ok(post("/api/customers"), customerJson("Yoldan Geçen " + n, ",\"sourceId\":" + place + ",\"wonById\":" + person));
        assertThat(JsonPath.<Object>read(byPlace, "$.wonById")).isNull();
        long self = num(byPlace, "$.id");
        assertThat(send(put("/api/customers/" + self), customerJson("Yoldan Geçen " + n, ",\"sourceId\":" + referral + ",\"referrerId\":" + self)).getStatus()).as("kendine referans olamaz").isEqualTo(422);

        // Liste parametriktir: yeni edinme şekli eklenir ve neyi soracağı seçilir
        ok(post("/api/definitions"), "{\"kind\":\"CUSTOMER_SOURCE\",\"name\":\"Fuar " + n + "\",\"behavior\":\"STAFF\",\"sort\":9,\"active\":true}");
        assertThat(JsonPath.<List<String>>read(ok(get("/api/lookup/definitions"), null), "$[?(@.name=='Fuar " + n + "')].behavior")).containsExactly("STAFF");
    }

    @Test
    void cihazNeredenBilgisi() throws Exception {
        long customer = num(ok(post("/api/customers"), customerJson("Cihazlı " + n, "")), "$.id");
        long sale = num(ok(post("/api/sales"), "{\"customerId\":" + customer + ",\"quote\":false,\"moveStock\":false,\"lines\":[{\"description\":\"Yazıcı\",\"qty\":1,\"unitPrice\":9000,\"vatRate\":20}]}"), "$.sale.id");
        String sold = ok(post("/api/devices"), deviceJson(customer, "S", ",\"origin\":\"SOLD\",\"saleId\":" + sale));
        assertThat(JsonPath.<String>read(sold, "$.origin")).isEqualTo("SOLD");
        assertThat(JsonPath.<String>read(sold, "$.saleNo")).startsWith("STS-");
        String other = ok(post("/api/devices"), deviceJson(customer, "O", ",\"origin\":\"OTHER\",\"boughtFrom\":\"Rakip Ofis " + n + "\""));
        assertThat(JsonPath.<String>read(other, "$.boughtFrom")).isEqualTo("Rakip Ofis " + n);
        assertThat(JsonPath.<List<String>>read(ok(get("/api/devices/bought-from"), null), "$")).contains("Rakip Ofis " + n);
        // Kiralık cihaz bizimdir: nereden alındığı sorulmaz
        String rented = ok(post("/api/devices"), deviceJson(customer, "K", ",\"ownership\":\"RENTED\",\"origin\":\"OTHER\",\"boughtFrom\":\"x\""));
        assertThat(JsonPath.<String>read(rented, "$.ownership")).isEqualTo("RENTED");
        assertThat(JsonPath.<Object>read(rented, "$.origin")).isNull();
        assertThat(JsonPath.<Object>read(ok(post("/api/devices"), deviceJson(customer, "B", "")), "$.origin")).as("belirtilmemiş kalabilir").isNull();
        long stranger = num(ok(post("/api/customers"), customerJson("Yabancı " + n, "")), "$.id");
        assertThat(send(post("/api/devices"), deviceJson(stranger, "Y", ",\"origin\":\"SOLD\",\"saleId\":" + sale)).getStatus()).as("başka müşterinin satışı bağlanamaz").isEqualTo(422);
    }

    @Test
    void servisFaturasizKapanirKdvsizBorcYazar() throws Exception {
        long customer = num(ok(post("/api/customers"), customerJson("Faturasız Servis " + n, "")), "$.id");
        long ticket = ticket(customer, num(ok(post("/api/devices"), deviceJson(customer, "F", "")), "$.id"));
        assertThat(send(post("/api/tickets/" + ticket + "/close-unbilled"), null).getStatus()).as("tamamlanmadan kapatılamaz").isEqualTo(422);
        ok(put("/api/tickets/" + ticket + "/billing"), "{\"laborCovered\":false,\"partsCovered\":false,\"laborRate\":750,\"laborFee\":1700}");
        complete(ticket);
        assertThat(JsonPath.<List<Boolean>>read(ok(get("/api/tickets?customerId=" + customer), null), "$[*].toInvoice")).containsExactly(true);

        // Cari servis olarak kapatma: KDV'siz 1700 borç yazılır, kayıt fatura bekleyenlerden çıkar
        ok(post("/api/tickets/" + ticket + "/close-unbilled"), null);
        assertThat(balance(customer)).isEqualTo(1700);
        String row = ok(get("/api/tickets?customerId=" + customer), null);
        assertThat(JsonPath.<List<Boolean>>read(row, "$[*].toInvoice")).containsExactly(false);
        assertThat(JsonPath.<List<Boolean>>read(row, "$[*].closedUnbilled")).containsExactly(true);
        assertThat(send(post("/api/tickets/" + ticket + "/invoice"), null).getStatus()).as("faturasız kapatılan kayıt faturalanamaz").isEqualTo(422);
        assertThat(send(post("/api/tickets/" + ticket + "/close-unbilled"), null).getStatus()).isEqualTo(422);
        assertThat(send(put("/api/tickets/" + ticket + "/billing"), "{\"laborCovered\":false,\"partsCovered\":false,\"laborRate\":750,\"laborFee\":1}").getStatus()).isEqualTo(422);

        // Kayda bağlı tahsilat borcu kapatır; ekstrede ödenmemiş belge olarak kalan görünür
        pay(customer, 700, ",\"linkKind\":\"TICKET\",\"linkId\":" + ticket);
        String statement = ok(get("/api/customers/" + customer + "/statement?open=true"), null);
        assertThat(JsonPath.<Number>read(statement, "$.closing").doubleValue()).isEqualTo(1000);
        assertThat(JsonPath.<List<String>>read(statement, "$.open[*].kind")).containsExactly("Servis");
        assertThat(JsonPath.<List<Number>>read(statement, "$.open[*].open").get(0).doubleValue()).isEqualTo(1000);

        // Geri alınınca borç ters kayıtla silinir; fatura kesilince KDV eklenir ve tahsilat yeni faturaya sayılır
        ok(post("/api/tickets/" + ticket + "/reopen-billing"), null);
        assertThat(balance(customer)).isEqualTo(-700);
        long invoice = num(ok(post("/api/tickets/" + ticket + "/invoice"), null), "$.invoiceId");
        ok(post("/api/invoices/" + invoice + "/issue"), null);
        assertThat(balance(customer)).as("1700 + %20 KDV - 700").isEqualTo(1340);
        assertThat(JsonPath.<Number>read(ok(get("/api/invoices/" + invoice), null), "$.openAmount").doubleValue()).isEqualTo(1340);
        assertThat(JsonPath.<List<String>>read(ok(get("/api/activity/TICKET/" + ticket), null), "$[?(@.flow==true)].message")).contains("Cari servis kapatması geri alındı", "Cari servis olarak kapatıldı, müşteriye 1.700,00 ₺ borç yazıldı");
    }

    @Test
    void servisinParasiSatistanYurur() throws Exception {
        long customer = num(ok(post("/api/customers"), customerJson("Satıştan Servis " + n, "")), "$.id");
        long ticket = ticket(customer, num(ok(post("/api/devices"), deviceJson(customer, "S", "")), "$.id"));
        String ticketNo = JsonPath.read(ok(get("/api/tickets/" + ticket), null), "$.ticket.no");
        ok(put("/api/tickets/" + ticket + "/billing"), "{\"laborCovered\":false,\"partsCovered\":false,\"laborRate\":750,\"laborFee\":1000}");
        complete(ticket);
        assertThat(sourced(customer)).as("faturalanmadan satış doğmaz").isEmpty();

        // Fatura oluştur: servis kalemlerini satışa bırakır, faturayı satış üretir. Satış servis kaydını kaynak olarak taşır
        long invoice = num(ok(post("/api/tickets/" + ticket + "/invoice"), null), "$.invoiceId");
        long sale = sourced(customer).get(0);
        String detail = ok(get("/api/sales/" + sale), null);
        assertThat(JsonPath.<String>read(detail, "$.sale.sourceKind")).isEqualTo("SERVICE");
        assertThat(JsonPath.<String>read(detail, "$.sale.sourceNo")).isEqualTo(ticketNo);
        assertThat(JsonPath.<String>read(detail, "$.sale.status")).isEqualTo("CONFIRMED");
        assertThat(num(detail, "$.sale.invoiceId")).isEqualTo(invoice);
        assertThat(JsonPath.<Number>read(detail, "$.sale.net").doubleValue()).isEqualTo(1000);
        assertThat(JsonPath.<Boolean>read(detail, "$.sale.movedStock")).as("stok serviste düştü, satış dokunmaz").isFalse();
        String inv = ok(get("/api/invoices/" + invoice), null);
        assertThat(inv).as("fatura yine servis kaynaklıdır ve servis numarasını taşır").contains("SERVICE", ticketNo);
        // Kaynaklı satış satış ekranından yönetilmez
        for (String action : new String[] {"cancel", "done", "invoice"}) assertThat(send(post("/api/sales/" + sale + "/" + action), null).getStatus()).as(action).isEqualTo(422);
        ok(post("/api/invoices/" + invoice + "/issue"), null);
        assertThat(balance(customer)).as("1000 + %20 KDV, tek kez").isEqualTo(1200);

        // Fatura iptal edilince satış da iptal olur (fatura bekleyenlerde iki kez görünmez); yeniden faturalanınca aynı satış canlanır
        pay(customer, 300, ",\"linkKind\":\"INVOICE\",\"linkId\":" + invoice);
        ok(post("/api/invoices/" + invoice + "/cancel"), null);
        assertThat(JsonPath.<String>read(ok(get("/api/sales/" + sale), null), "$.sale.status")).isEqualTo("CANCELLED");
        assertThat(balance(customer)).isEqualTo(-300);
        long again = num(ok(post("/api/tickets/" + ticket + "/invoice"), null), "$.invoiceId");
        assertThat(sourced(customer)).as("tek kaynak, tek satış").containsExactly(sale);
        assertThat(num(ok(get("/api/sales/" + sale), null), "$.sale.invoiceId")).isEqualTo(again);
        ok(post("/api/invoices/" + again + "/issue"), null);
        assertThat(JsonPath.<Number>read(ok(get("/api/invoices/" + again), null), "$.openAmount").doubleValue()).as("iptal edilen faturaya girilen tahsilat yeni faturaya sayılır").isEqualTo(900);
        ok(post("/api/invoices/" + again + "/cancel"), null);

        // Cari servis olarak kapatınca da Satışlar listesinde görünür; borç bir kez yazılır (KDV'siz) ve kalan borç satışta da doğru görünür
        ok(post("/api/tickets/" + ticket + "/close-unbilled"), null);
        assertThat(balance(customer)).as("1000 borç - 300 tahsilat").isEqualTo(700);
        String done = ok(get("/api/sales/" + sale), null);
        assertThat(JsonPath.<String>read(done, "$.sale.status")).isEqualTo("DONE");
        assertThat(JsonPath.<Number>read(done, "$.openAmount").doubleValue()).isEqualTo(700);
        assertThat(JsonPath.<List<String>>read(ok(get("/api/customers/" + customer + "/statement?open=true"), null), "$.open[*].kind")).as("açık belge tek satırdır").containsExactly("Servis");
        // Borcu satış yazar ve hareket satışa bağlıdır; müşteri yine "Cari servis, SRV-..." görür
        var debt = jdbc.sql("select type, reference, note, link_kind, link_id from ledger_entry where customer_id = :c and debit = 1000 order by id desc limit 1").param("c", customer)
                .query((rs, i) -> List.of(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), String.valueOf(rs.getLong(5)))).single();
        assertThat(debt).containsExactly("SERVICE", ticketNo, "Cari servis", "SALE", String.valueOf(sale));
        assertThat(JsonPath.<List<String>>read(ok(get("/api/customers/" + customer + "/statement"), null), "$.rows[*].label")).contains("Cari servis");
        ok(post("/api/tickets/" + ticket + "/reopen-billing"), null);
        assertThat(JsonPath.<String>read(ok(get("/api/sales/" + sale), null), "$.sale.status")).isEqualTo("CANCELLED");
        assertThat(balance(customer)).isEqualTo(-300);
    }

    /** Müşterinin, bir kaynaktan (servis kaydı gibi) doğmuş satışları. */
    private List<Long> sourced(long customer) {
        return jdbc.sql("select id from sale_order where customer_id = :c and source_kind is not null order by id").param("c", customer).query(Long.class).list();
    }

    @Test
    void faturasizKapatilanKayitIptalEdilinceBorcGeriAlinir() throws Exception {
        long customer = num(ok(post("/api/customers"), customerJson("İptal Servis " + n, "")), "$.id");
        long ticket = ticket(customer, num(ok(post("/api/devices"), deviceJson(customer, "I", "")), "$.id"));
        ok(put("/api/tickets/" + ticket + "/billing"), "{\"laborCovered\":false,\"partsCovered\":false,\"laborRate\":750,\"laborFee\":600}");
        complete(ticket);
        ok(post("/api/tickets/" + ticket + "/close-unbilled"), null);
        assertThat(balance(customer)).isEqualTo(600);
        // Tamamlanmış kayıt yeniden açılınca (İşlemde) yazılan borç geri alınır
        ok(put("/api/tickets/" + ticket + "/status"), "{\"status\":\"IN_PROGRESS\"}");
        assertThat(balance(customer)).isZero();
        assertThat(JsonPath.<List<Boolean>>read(ok(get("/api/tickets?customerId=" + customer), null), "$[*].closedUnbilled")).containsExactly(false);

        // Ücretsiz iş (garanti gibi): borç yazılmaz, kayıt yalnızca kapanır
        long free = ticket(customer, num(ok(post("/api/devices"), deviceJson(customer, "G", "")), "$.id"));
        ok(put("/api/tickets/" + free + "/billing"), "{\"laborCovered\":true,\"partsCovered\":true,\"laborRate\":750}");
        complete(free);
        ok(post("/api/tickets/" + free + "/close-unbilled"), null);
        assertThat(balance(customer)).isZero();
    }

    @Test
    void faturaIptalindeTahsilatIseTasinir() throws Exception {
        long customer = num(ok(post("/api/customers"), customerJson("İptal Fatura " + n, "")), "$.id");
        long sale = num(ok(post("/api/sales"), "{\"customerId\":" + customer + ",\"quote\":false,\"moveStock\":false,\"lines\":[{\"description\":\"Kurulum\",\"qty\":1,\"unitPrice\":1000,\"vatRate\":20}]}"), "$.sale.id");
        long invoice = num(ok(post("/api/sales/" + sale + "/invoice"), null), "$.invoiceId");
        ok(post("/api/invoices/" + invoice + "/issue"), null);
        pay(customer, 500, ",\"linkKind\":\"INVOICE\",\"linkId\":" + invoice);
        long payment = ((Number) JsonPath.<List<Object>>read(ok(get("/api/customers/" + customer + "/ledger"), null), "$[?(@.type=='PAYMENT')].id").get(0)).longValue();
        assertThat(JsonPath.<String>read(ok(get("/api/customers/payments/" + payment), null), "$.linkKind")).isEqualTo("INVOICE");

        // İptal: para iade edilmez, müşterinin alacağı olur; tahsilat faturanın çıktığı satışa bağlanır
        ok(post("/api/invoices/" + invoice + "/cancel"), null);
        assertThat(balance(customer)).isEqualTo(-500);
        String moved = ok(get("/api/customers/payments/" + payment), null);
        assertThat(JsonPath.<String>read(moved, "$.linkKind")).isEqualTo("SALE");
        assertThat(num(moved, "$.linkId")).isEqualTo(sale);

        // Yeniden faturalanınca tahsilat yeni faturaya sayılır
        long again = num(ok(post("/api/sales/" + sale + "/invoice"), null), "$.invoiceId");
        ok(post("/api/invoices/" + again + "/issue"), null);
        assertThat(JsonPath.<Number>read(ok(get("/api/invoices/" + again), null), "$.openAmount").doubleValue()).isEqualTo(700);

        // Cari servis olarak kapatılırsa da aynı tahsilat satışın KDV'siz borcundan düşer
        ok(post("/api/invoices/" + again + "/cancel"), null);
        String done = ok(post("/api/sales/" + sale + "/done"), null);
        assertThat(JsonPath.<Number>read(done, "$.openAmount").doubleValue()).as("1000 KDV'siz borç - 500 tahsilat").isEqualTo(500);
        assertThat(balance(customer)).isEqualTo(500);
    }

    @Test
    void tahsilatKaydiIptalVeParaIadesi() throws Exception {
        long customer = num(ok(post("/api/customers"), customerJson("Tahsilatlı " + n, "")), "$.id");
        long sale = num(ok(post("/api/sales"), "{\"customerId\":" + customer + ",\"quote\":false,\"moveStock\":false,\"done\":true,\"lines\":[{\"description\":\"Bakım\",\"qty\":1,\"unitPrice\":1000,\"vatRate\":20}]}"), "$.sale.id");
        assertThat(balance(customer)).as("faturasız satışta KDV yok").isEqualTo(1000);
        double bank = bankTotal();
        pay(customer, 400, ",\"note\":\"Ankara şubesi gönderdi\",\"senderAccount\":\"TR22 0006 4000 0011\",\"linkKind\":\"SALE\",\"linkId\":" + sale);
        assertThat(bankTotal() - bank).isEqualTo(400);
        String ledger = ok(get("/api/customers/" + customer + "/ledger"), null);
        long payment = ((Number) JsonPath.<List<Object>>read(ledger, "$[?(@.type=='PAYMENT')].id").get(0)).longValue();
        assertThat(JsonPath.<List<String>>read(ledger, "$[?(@.type=='PAYMENT')].senderAccount")).containsExactly("TR22 0006 4000 0011");
        assertThat(JsonPath.<List<String>>read(ok(get("/api/customers/" + customer + "/sender-accounts"), null), "$")).containsExactly("TR22 0006 4000 0011");

        // Tahsilatın kendi sayfası: açıklama düzeltilir, not düşülür, geçmişi tutulur; tutar değişmez
        ok(put("/api/customers/payments/" + payment), "{\"note\":\"İstanbul şubesi gönderdi\",\"senderAccount\":\"TR22 0006 4000 0011\"}");
        String page = ok(get("/api/customers/payments/" + payment), null);
        assertThat(JsonPath.<String>read(page, "$.note")).isEqualTo("İstanbul şubesi gönderdi");
        assertThat(JsonPath.<Number>read(page, "$.amount").doubleValue()).isEqualTo(400);
        ok(post("/api/comments/PAYMENT/" + payment), "{\"body\":\"Dekont e-postayla geldi\"}");
        assertThat(JsonPath.<List<String>>read(ok(get("/api/activity/PAYMENT/" + payment), null), "$[?(@.flow==true)].message")).hasSize(1);

        // İptal: cari ve kasa ters kayıtla düzelir, satış yeniden açık görünür; ikinci kez iptal edilemez
        ok(post("/api/customers/payments/" + payment + "/cancel"), null);
        assertThat(balance(customer)).isEqualTo(1000);
        assertThat(bankTotal() - bank).isZero();
        assertThat(JsonPath.<Number>read(ok(get("/api/sales/" + sale), null), "$.openAmount").doubleValue()).isEqualTo(1000);
        assertThat(JsonPath.<Boolean>read(ok(get("/api/customers/payments/" + payment), null), "$.cancelled")).isTrue();
        assertThat(send(post("/api/customers/payments/" + payment + "/cancel"), null).getStatus()).isEqualTo(422);

        // Fazla ödeme müşterinin alacağı olur; para iadesi alacağı kapatır ve kasadan çıkar
        pay(customer, 1500, "");
        assertThat(balance(customer)).isEqualTo(-500);
        ok(post("/api/customers/" + customer + "/refunds"), "{\"amount\":500,\"methodId\":" + definition("Havale/EFT") + ",\"date\":\"" + LocalDate.now() + "\",\"note\":\"Fazla ödeme iadesi\"}");
        assertThat(balance(customer)).isZero();
        assertThat(bankTotal() - bank).isEqualTo(1000);

        // Ekstre: aralıktan önceki hareketler devreden bakiyede toplanır
        String all = ok(get("/api/customers/" + customer + "/statement"), null);
        assertThat(JsonPath.<Number>read(all, "$.closing").doubleValue()).isZero();
        assertThat(JsonPath.<List<Object>>read(all, "$.rows")).hasSize(5);
        String later = ok(get("/api/customers/" + customer + "/statement?from=" + LocalDate.now().plusDays(1)), null);
        assertThat(JsonPath.<List<Object>>read(later, "$.rows")).isEmpty();
        assertThat(JsonPath.<Number>read(later, "$.opening").doubleValue()).isZero();
        assertThat(send(get("/api/mail/pdf/CUSTOMER/" + customer + "?open=true"), null).getContentAsByteArray()).as("ekstre PDF'e çevrilir").startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));
    }

    @Test
    void tevkifatKodlariVeKdvOranlariAyarlardanYonetilir() throws Exception {
        String code = String.valueOf(700 + n % 200);
        ok(post("/api/settings/withholding-codes"), "{\"code\":\"" + code + "\",\"name\":\"Deneme hizmeti\",\"tenths\":5,\"active\":true}");
        assertThat(send(post("/api/settings/withholding-codes"), "{\"code\":\"" + code + "\",\"name\":\"Tekrar\",\"tenths\":5,\"active\":true}").getStatus()).isEqualTo(422);
        assertThat(JsonPath.<List<Integer>>read(ok(get("/api/lookup/withholding-codes"), null), "$[?(@.code=='" + code + "')].tenths")).containsExactly(5);
        // Oran güncellenir; müşteride kullanılan kod silinemez, pasife alınır ve yeni seçimlerde çıkmaz
        ok(put("/api/settings/withholding-codes/" + code), "{\"code\":\"" + code + "\",\"name\":\"Deneme hizmeti\",\"tenths\":9,\"active\":true}");
        ok(post("/api/customers"), customerJson("Tevkifatlı " + n, "").replace("\"withholdingCode\":null", "\"withholdingCode\":\"" + code + "\""));
        assertThat(send(delete("/api/settings/withholding-codes/" + code), null).getStatus()).isEqualTo(422);
        ok(put("/api/settings/withholding-codes/" + code), "{\"code\":\"" + code + "\",\"name\":\"Deneme hizmeti\",\"tenths\":9,\"active\":false}");
        assertThat(JsonPath.<List<Object>>read(ok(get("/api/lookup/withholding-codes"), null), "$[?(@.code=='" + code + "')]")).isEmpty();

        // KDV oran listesi: sıralı ve tekrarsız saklanır
        String settings = ok(get("/api/settings"), null);
        String rates = JsonPath.read(settings, "$.vatRates");
        assertThat(JsonPath.<String>read(ok(put("/api/settings"), settings.replace("\"vatRates\":\"" + rates + "\"", "\"vatRates\":\"20, 10,1,0, 10\"")), "$.vatRates")).isEqualTo("0,1,10,20");
        assertThat(send(put("/api/settings"), settings.replace("\"vatRates\":\"" + rates + "\"", "\"vatRates\":\"yirmi\"")).getStatus()).isEqualTo(400);
    }

    @Test
    void devirHareketleriKasayiEtkilemez() throws Exception {
        long customer = num(ok(post("/api/customers"), customerJson("Devirli " + n, "")), "$.id");
        double bank = bankTotal();
        // Eski defterden gelen borç ve tahsilatlar kendi tarihleriyle girilir
        ok(post("/api/customers/" + customer + "/carry"), "[{\"date\":\"2023-03-09\",\"debit\":330,\"note\":\"Toner\"},{\"date\":\"2023-03-20\",\"credit\":130,\"method\":\"EFT\"},{\"date\":\"2024-05-09\",\"debit\":1176}]");
        assertThat(balance(customer)).isEqualTo(1376);
        assertThat(bankTotal()).as("devir kasaya ve bankaya yazılmaz").isEqualTo(bank);
        String ledger = ok(get("/api/customers/" + customer + "/ledger"), null);
        assertThat(JsonPath.<List<String>>read(ledger, "$[*].type")).containsOnly("CARRY");
        assertThat(JsonPath.<List<String>>read(ledger, "$[*].date")).containsExactly("2024-05-09", "2023-03-20", "2023-03-09");
        // Devreden borç vadesi geçmiş borçtur; ekstrede "Devir" olarak görünür, sonraki tahsilat onu kapatır
        assertThat(JsonPath.<Number>read(ok(get("/api/customers/" + customer), null), "$.overdue").doubleValue()).isEqualTo(1376);
        assertThat(JsonPath.<List<String>>read(ok(get("/api/customers/" + customer + "/statement"), null), "$.rows[*].label")).contains("Devir", "Devir, EFT");
        pay(customer, 1376, "");
        assertThat(balance(customer)).isZero();
        assertThat(send(post("/api/customers/" + customer + "/carry"), "[{\"date\":\"2023-03-09\"}]").getStatus()).as("tutarsız devir olmaz").isEqualTo(422);
    }

    @Test
    void devirHareketiDuzeltilirVeSilinir() throws Exception {
        long customer = num(ok(post("/api/customers"), customerJson("Devir düzeltilen " + n, "")), "$.id");
        double bank = bankTotal();
        ok(post("/api/customers/" + customer + "/carry"), "[{\"date\":\"2023-03-09\",\"debit\":330,\"note\":\"Toner\"},{\"date\":\"2023-03-20\",\"debit\":500,\"credit\":130}]");
        String ledger = ok(get("/api/customers/" + customer + "/ledger"), null);
        long first = num(ledger, "$[1].id"), second = num(ledger, "$[0].id");
        // Yanlış girilen tutar ve tarih yerinde düzeltilir; ters kayıt atılmaz
        ok(put("/api/customers/carry/" + first), "{\"date\":\"2023-03-10\",\"debit\":350,\"note\":\"Toner ve drum\"}");
        assertThat(balance(customer)).isEqualTo(720);
        ledger = ok(get("/api/customers/" + customer + "/ledger"), null);
        assertThat(JsonPath.<List<Object>>read(ledger, "$[*]")).hasSize(2);
        assertThat(JsonPath.<String>read(ledger, "$[1].date")).isEqualTo("2023-03-10");
        assertThat(JsonPath.<String>read(ledger, "$[1].note")).isEqualTo("Toner ve drum");
        assertThat(send(put("/api/customers/carry/" + first), "{\"date\":\"2023-03-10\"}").getStatus()).as("tutarsız devir olmaz").isEqualTo(422);
        ok(delete("/api/customers/carry/" + second), null);
        assertThat(balance(customer)).isEqualTo(350);
        assertThat(bankTotal()).as("devir kasaya ve bankaya yazılmaz").isEqualTo(bank);
        assertThat(ok(get("/api/activity/CUSTOMER/" + customer), null)).as("değişiklik geçmişte görünür").contains("Devir hareketi düzeltildi", "Devir hareketi silindi");
        // Devir dışındaki hareket bu yoldan değiştirilemez
        pay(customer, 100, "");
        long payment = num(ok(get("/api/customers/" + customer + "/ledger"), null), "$[0].id");
        assertThat(send(put("/api/customers/carry/" + payment), "{\"date\":\"2023-03-10\",\"debit\":1}").getStatus()).isEqualTo(404);
        assertThat(send(delete("/api/customers/carry/" + payment), null).getStatus()).isEqualTo(404);
        assertThat(balance(customer)).isEqualTo(250);
    }

    @Test
    void devirBorcuSatisaVeFaturayaCevrilir() throws Exception {
        long customer = num(ok(post("/api/customers"), customerJson("Geçmişli " + n, "")), "$.id");
        double bank = bankTotal();
        // Eski defter: 2023'te KDV'li bir fatura (545 + %18 = 643,10) aynı satırda tahsilatıyla, faturasız bir iş (400) ve kalemi bilinmeyen bir borç (250)
        ok(post("/api/customers/" + customer + "/carry"), "[{\"date\":\"2023-04-01\",\"debit\":643.10,\"credit\":643.10,\"note\":\"şekerbank\"},{\"date\":\"2023-04-17\",\"debit\":400},{\"date\":\"2023-05-02\",\"debit\":250}]");
        String ledger = ok(get("/api/customers/" + customer + "/ledger"), null);
        long invoiced = num(ledger, "$[2].id"), unbilled = num(ledger, "$[1].id"), plain = num(ledger, "$[0].id");
        String items = "[{\"entryId\":" + invoiced + ",\"vatRate\":18,\"lines\":[{\"description\":\"Mavi toner\",\"qty\":1,\"unitPrice\":272.5},{\"description\":\"Kırmızı toner\",\"qty\":1,\"unitPrice\":272.5}]},"
                + "{\"entryId\":" + unbilled + ",\"lines\":[{\"description\":\"Kapak menteşe\",\"qty\":1,\"unitPrice\":130},{\"description\":\"Bakım\",\"qty\":1,\"unitPrice\":270}]}]";
        // Tutmayan kalem hiçbir şeyi değiştirmez
        assertThat(send(post("/api/sales/history/" + customer), items.replace("\"unitPrice\":270", "\"unitPrice\":275")).getStatus()).isEqualTo(422);
        assertThat(JsonPath.<List<String>>read(ok(get("/api/customers/" + customer + "/ledger"), null), "$[*].type")).containsOnly("CARRY");
        assertThat(JsonPath.<Integer>read(ok(post("/api/sales/history/" + customer), items), "$.converted")).isEqualTo(2);

        // Bakiye değişmez, kasa etkilenmez; aynı satırlar belgenin hareketi olur, satırdaki tahsilat devir olarak kalır
        assertThat(balance(customer)).isEqualTo(650);
        assertThat(bankTotal()).isEqualTo(bank);
        var rows = jdbc.sql("select id, type, entry_date, debit, credit, reference, link_kind from ledger_entry where customer_id = :c order by id").param("c", customer)
                .query((rs, i) -> rs.getLong(1) + " " + rs.getString(2) + " " + rs.getString(3) + " " + rs.getBigDecimal(4) + " " + rs.getBigDecimal(5) + " " + rs.getString(6) + " " + rs.getString(7)).list();
        assertThat(rows).hasSize(4);
        assertThat(rows.get(0)).startsWith(invoiced + " INVOICE 2023-04-01 643.10 0.00 FTR-2023-");
        assertThat(rows.get(1)).startsWith(unbilled + " SALE 2023-04-17 400.00 0.00 STS-2023-").endsWith("SALE");
        assertThat(rows.get(2)).startsWith(plain + " CARRY 2023-05-02 250.00");
        assertThat(rows.get(3)).contains("CARRY 2023-04-01 0.00 643.10");

        // Fatura o tarihle kesilmiş görünür ve satışına bağlıdır; faturasız satış tamamlanmış ve KDV'sizdir
        long invoiceId = jdbc.sql("select id from invoice where customer_id = :c").param("c", customer).query(Long.class).single();
        String invoice = ok(get("/api/invoices/" + invoiceId), null);
        assertThat(invoice).contains("ISSUED", "2023-04-01", "Mavi toner");
        var sales = jdbc.sql("select status || ' ' || order_date || ' ' || net || ' ' || vat || ' ' || coalesce(invoice_id, 0) from sale_order where customer_id = :c order by order_date").param("c", customer).query(String.class).list();
        assertThat(sales).containsExactly("CONFIRMED 2023-04-01 545.00 98.10 " + invoiceId, "DONE 2023-04-17 400.00 0.00 0");
        // Açık borç belgelere dağılır: 650 ₺ borç, en eski fatura ödenmiş sayılır
        String statement = ok(get("/api/customers/" + customer + "/statement?open=true"), null);
        assertThat(JsonPath.<Number>read(statement, "$.closing").doubleValue()).isEqualTo(650);
        assertThat(JsonPath.<List<String>>read(ok(get("/api/customers/" + customer + "/given"), null), "$[*].name")).contains("Mavi toner", "Kapak menteşe");
        // Aynı satır ikinci kez çevrilemez
        assertThat(send(post("/api/sales/history/" + customer), items).getStatus()).isEqualTo(422);
    }

    @Test
    void borcunYasiAyarlardanVeTarihAraligiyla() throws Exception {
        long customer = num(ok(post("/api/customers"), customerJson("Eski borçlu " + n, "")), "$.id");
        ok(post("/api/customers/" + customer + "/carry"), "[{\"date\":\"2020-02-10\",\"debit\":700}]");
        // Varsayılan sınırlar 3, 12, 36 ay: dört dilim; müşteri en eski dilimde
        String aging = ok(get("/api/customers/aging"), null);
        assertThat(JsonPath.<List<String>>read(aging, "$[*].label")).containsExactly("Son 3 ay içinde hareketi var", "3 ay - 1 yıl arası hareketsiz", "1 yıl - 3 yıl arası hareketsiz", "3 yıldan uzun süredir hareketsiz");
        assertThat(JsonPath.<List<String>>read(ok(get("/api/customers/page?yas=y36%2B"), null), "$.rows[*].title")).contains("Eski borçlu " + n);
        // Firma sınırları kendisi yazar: 6 ve 24 ay → üç dilim
        String settings = ok(get("/api/settings"), null);
        String current = JsonPath.read(settings, "$.agingMonths");
        try {
            ok(put("/api/settings"), settings.replace("\"agingMonths\":\"" + current + "\"", "\"agingMonths\":\"24, 6\""));
            assertThat(JsonPath.<List<String>>read(ok(get("/api/customers/aging"), null), "$[*].key")).containsExactly("y6", "y24", "y24+");
        } finally {
            ok(put("/api/settings"), settings);
        }
        // Hazır dilimlere sığmayan soru: son hareketi şu tarihler arasında, en az şu kadar borçlu
        String range = ok(get("/api/customers/page?f=borclu&sonFrom=2020-01-01&sonTo=2020-12-31&minBorc=500"), null);
        assertThat(JsonPath.<List<String>>read(range, "$.rows[*].title")).contains("Eski borçlu " + n);
        assertThat(JsonPath.<List<String>>read(range, "$.rows[?(@.title == 'Eski borçlu " + n + "')].lastMove")).containsExactly("2020-02-10");
        assertThat(JsonPath.<List<String>>read(ok(get("/api/customers/page?f=borclu&sonFrom=2020-01-01&sonTo=2020-12-31&minBorc=800"), null), "$.rows[*].title")).doesNotContain("Eski borçlu " + n);
    }

    // ---- yardımcılar

    private String customerJson(String title, String more) {
        return "{\"title\":\"" + title + "\",\"withholdingCode\":null,\"paymentDays\":30,\"active\":true" + more + "}";
    }

    private String deviceJson(long customer, String tag, String more) {
        return "{\"customerId\":" + customer + ",\"brand\":\"Canon\",\"model\":\"iR 2630\",\"serialNo\":\"MN-" + n + "-" + tag + "\",\"color\":false,\"active\":true" + more + "}";
    }

    private long ticket(long customer, long device) throws Exception {
        long tech = users.findByUsername("teknik").orElseThrow().getId();
        return num(ok(post("/api/tickets"), "{\"customerId\":" + customer + ",\"deviceId\":" + device + ",\"typeId\":" + definition("Arıza") + ",\"priority\":\"NORMAL\",\"complaint\":\"Kağıt sıkıştırıyor\",\"technicianId\":" + tech + "}"), "$.id");
    }

    private void complete(long ticket) throws Exception {
        ok(put("/api/tickets/" + ticket + "/status"), "{\"status\":\"COMPLETED\",\"resolution\":\"Onarıldı\"}");
    }

    private void pay(long customer, int amount, String more) throws Exception {
        ok(post("/api/customers/" + customer + "/payments"), "{\"amount\":" + amount + ",\"methodId\":" + definition("Havale/EFT") + ",\"date\":\"" + LocalDate.now() + "\"" + more + "}");
    }

    private double balance(long customer) throws Exception {
        return JsonPath.<Number>read(ok(get("/api/customers/" + customer), null), "$.balance").doubleValue();
    }

    /** Bütün kasa ve banka hesaplarındaki toplam para. */
    private double bankTotal() {
        return jdbc.sql("select coalesce(sum(amount), 0) from money_entry").query(Double.class).single();
    }

    private long definition(String name) throws Exception {
        return ((Number) JsonPath.<List<Object>>read(ok(get("/api/lookup/definitions"), null), "$[?(@.name=='" + name + "')].id").get(0)).longValue();
    }

    private static long num(String json, String path) {
        return ((Number) JsonPath.read(json, path)).longValue();
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder req, String json) throws Exception {
        req.with(user("admin").roles("ADMIN")).with(csrf());
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return mvc.perform(req).andReturn().getResponse();
    }

    private String ok(MockHttpServletRequestBuilder req, String json) throws Exception {
        MockHttpServletResponse r = send(req, json);
        String body = r.getContentAsString(StandardCharsets.UTF_8);
        assertThat(r.getStatus()).as(body).isEqualTo(200);
        return body;
    }
}
