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
            u.setRole(AppUser.Role.TECHNICIAN);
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

        // Faturasız kapatma: KDV'siz 1700 borç yazılır, kayıt fatura bekleyenlerden çıkar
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
        assertThat(JsonPath.<List<String>>read(ok(get("/api/activity/TICKET/" + ticket), null), "$[?(@.flow==true)].message")).contains("Faturasız kapatma geri alındı", "Faturasız kapatıldı, müşteriye 1.700,00 ₺ borç yazıldı");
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

        // Faturasız kapatılırsa da aynı tahsilat satışın KDV'siz borcundan düşer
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
