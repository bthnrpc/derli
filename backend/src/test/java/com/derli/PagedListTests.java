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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Sayfalı listeler (kullanıcı kuralı, 21 Aralık 2026): liste ekranı bütün tabloyu indirmez; arama, süzgeç, sıralama, gruplama,
 * süzgeç sayıları ve özetler sunucuda hesaplanır, kayıtlar sayfa sayfa gelir.
 */
@SpringBootTest(properties = {"derli.admin-password=test-sifre-1"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PagedListTests {
    private static final AtomicInteger SEQ = new AtomicInteger(900);
    @Autowired MockMvc mvc;
    @Autowired org.springframework.jdbc.core.simple.JdbcClient jdbc;
    @Autowired AppUserRepository users;
    private int n;
    private String mark;

    @BeforeEach
    void setUp() {
        n = SEQ.incrementAndGet();
        mark = "Sayfa" + n;
        if (users.findByUsername("usta").isEmpty()) {
            AppUser u = new AppUser();
            u.setUsername("usta");
            u.setFullName("Usta Teknisyen");
            u.setPasswordHash("x");
            u.setRole(AppUser.Role.USER);
                u.setAccessRoleId(TestRoles.id(jdbc, "Saha"));
            users.save(u);
        }
    }

    @Test
    void musteriVeCihazListesiSayfaSayfaGelir() throws Exception {
        long a = customer("Akın " + mark, "Ankara"), b = customer("Bora " + mark, "Bursa"), c = customer("Cem " + mark, "Ankara");
        // Arama sunucuda yapılır; toplam bütün eşleşenleri, satırlar yalnızca istenen sayfayı verir
        String first = ok(get("/api/customers/page?q=" + mark + "&size=2"), null);
        assertThat(num(first, "$.total")).isEqualTo(3);
        assertThat(JsonPath.<List<String>>read(first, "$.rows[*].title")).containsExactly("Akın " + mark, "Bora " + mark);
        assertThat(JsonPath.<List<String>>read(ok(get("/api/customers/page?q=" + mark + "&size=2&page=1"), null), "$.rows[*].title")).containsExactly("Cem " + mark);
        // Sıralama ve gruplama sunucuda: grup sayıları henüz yüklenmemiş kayıtları da sayar
        assertThat(JsonPath.<List<String>>read(ok(get("/api/customers/page?q=" + mark + "&sort=title&desc=true&size=1"), null), "$.rows[*].title")).containsExactly("Cem " + mark);
        String grouped = ok(get("/api/customers/page?q=" + mark + "&group=sehir&size=1"), null);
        assertThat(JsonPath.<Integer>read(grouped, "$.facets.groups.Ankara")).isEqualTo(2);
        assertThat(JsonPath.<List<String>>read(grouped, "$.rows[*].city")).containsExactly("Ankara");
        // Bakiye süzgeci ve sayısı: faturasız satış Bora'yı borçlu yapar
        ok(post("/api/sales"), "{\"customerId\":" + b + ",\"quote\":false,\"moveStock\":false,\"done\":true,\"lines\":[{\"description\":\"Toner\",\"qty\":1,\"unitPrice\":300,\"vatRate\":20}]}");
        String debtors = ok(get("/api/customers/page?q=" + mark + "&f=borclu"), null);
        assertThat(JsonPath.<List<String>>read(debtors, "$.rows[*].title")).containsExactly("Bora " + mark);
        assertThat(JsonPath.<Number>read(debtors, "$.rows[0].balance").doubleValue()).isEqualTo(300);
        assertThat(JsonPath.<Integer>read(ok(get("/api/customers/page?q=" + mark), null), "$.facets.counts.borclu")).isEqualTo(1);
        assertThat(JsonPath.<List<String>>read(ok(get("/api/customers/page?q=" + mark + "&sort=balance&desc=true&size=1"), null), "$.rows[*].title")).containsExactly("Bora " + mark);

        // Cihazlar: nereden süzgeci ve gruplama
        ok(post("/api/devices"), device(a, "A", ",\"origin\":\"OTHER\",\"boughtFrom\":\"Rakip\""));
        ok(post("/api/devices"), device(a, "B", ",\"origin\":\"SOLD\""));
        ok(post("/api/devices"), device(c, "C", ""));
        assertThat(num(ok(get("/api/devices/page?q=" + mark), null), "$.total")).isEqualTo(3);
        assertThat(JsonPath.<List<String>>read(ok(get("/api/devices/page?q=" + mark + "&where=OTHER"), null), "$.rows[*].boughtFrom")).containsExactly("Rakip");
        assertThat(num(ok(get("/api/devices/page?q=" + mark + "&where=NONE"), null), "$.total")).as("belirtilmemiş").isEqualTo(1);
        assertThat(num(ok(get("/api/devices/page?customerId=" + a), null), "$.total")).isEqualTo(2);
        assertThat(JsonPath.<Integer>read(ok(get("/api/devices/page?q=" + mark + "&group=nereden"), null), "$.facets.groups.SOLD")).isEqualTo(1);
        // Bilinen ad: resmî unvanı farklı olan müşteri günlük adıyla da aranır ve seçim kutularında o adla görünür
        ok(post("/api/customers"), "{\"title\":\"Resmi Vakıf " + mark + "\",\"alias\":\"Çınaraltı" + n + "\",\"withholdingCode\":null,\"paymentDays\":30,\"active\":true}");
        assertThat(JsonPath.<List<String>>read(ok(get("/api/customers/page?q=cinaralti" + n), null), "$.rows[*].title")).containsExactly("Resmi Vakıf " + mark);
        assertThat(JsonPath.<List<String>>read(ok(get("/api/lookup/customers"), null), "$[*].label")).contains("Resmi Vakıf " + mark + " (Çınaraltı" + n + ")");
        // Müşteri sayfasının özeti: sekme sayıları listeler indirilmeden gelir
        String summary = ok(get("/api/customers/" + a + "/summary"), null);
        assertThat(JsonPath.<Integer>read(summary, "$.counts.devices")).isEqualTo(2);
        assertThat(JsonPath.<List<Object>>read(summary, "$.flow")).hasSize(12);
    }

    @Test
    void servisKayitlariSuzgecVeSayilarSunucuda() throws Exception {
        long customer = customer("Servisli " + mark, "İzmir");
        long d1 = num(ok(post("/api/devices"), device(customer, "S1", "")), "$.id"), d2 = num(ok(post("/api/devices"), device(customer, "S2", "")), "$.id");
        long tech = users.findByUsername("usta").orElseThrow().getId();
        long open = ticket(customer, d1, tech, "NORMAL"), urgent = ticket(customer, d2, null, "URGENT"), done = ticket(customer, d1, tech, "NORMAL");
        ok(put("/api/tickets/" + done + "/billing"), "{\"laborCovered\":false,\"partsCovered\":false,\"laborRate\":750,\"laborFee\":500}");
        ok(put("/api/tickets/" + done + "/status"), "{\"status\":\"COMPLETED\",\"resolution\":\"Onarıldı\"}");

        String all = ok(get("/api/tickets/page?customerId=" + customer), null);
        assertThat(num(all, "$.total")).isEqualTo(3);
        assertThat(JsonPath.<Integer>read(all, "$.facets.presets.ACTIVE")).isEqualTo(2);
        assertThat(JsonPath.<Integer>read(all, "$.facets.presets.URGENT")).isEqualTo(1);
        assertThat(JsonPath.<Integer>read(all, "$.facets.presets.UNASSIGNED")).isEqualTo(1);
        assertThat(JsonPath.<Integer>read(all, "$.facets.presets.TO_INVOICE")).isEqualTo(1);
        assertThat(JsonPath.<Integer>read(all, "$.facets.where.CUSTOMER")).isEqualTo(3);
        assertThat(JsonPath.<List<Integer>>read(ok(get("/api/tickets/page?customerId=" + customer + "&f=TO_INVOICE"), null), "$.rows[*].id")).containsExactly((int) done);
        assertThat(JsonPath.<List<Boolean>>read(ok(get("/api/tickets/page?customerId=" + customer + "&f=TO_INVOICE"), null), "$.rows[*].toInvoice")).containsExactly(true);
        assertThat(JsonPath.<List<Integer>>read(ok(get("/api/tickets/page?customerId=" + customer + "&f=URGENT"), null), "$.rows[*].id")).containsExactly((int) urgent);
        assertThat(num(ok(get("/api/tickets/page?customerId=" + customer + "&tech=0"), null), "$.total")).as("atanmamış").isEqualTo(1);
        assertThat(num(ok(get("/api/tickets/page?customerId=" + customer + "&active=true"), null), "$.total")).as("pano: açık işler").isEqualTo(2);
        assertThat(num(ok(get("/api/tickets/page?q=" + mark + "-S2"), null), "$.total")).as("seri numarasıyla arama").isEqualTo(1);
        // Sıradaki işler: önce acil
        assertThat(JsonPath.<List<Integer>>read(ok(get("/api/tickets/page?customerId=" + customer + "&f=ACTIVE&sort=queue&size=1"), null), "$.rows[*].id")).containsExactly((int) urgent);
        // Gruplama: grup sayıları sunucudan gelir
        String byTech = ok(get("/api/tickets/page?customerId=" + customer + "&group=tech&size=1"), null);
        assertThat(JsonPath.<Integer>read(byTech, "$.facets.groups['" + tech + "']")).isEqualTo(2);
        // Teknisyen yalnızca kendi ve atanmamış kayıtları görür, fatura bilgisini görmez
        String mine = body(send("usta", "TECHNICIAN", get("/api/tickets/page?customerId=" + customer), null));
        assertThat(num(mine, "$.total")).isEqualTo(3);
        assertThat(JsonPath.<List<Boolean>>read(mine, "$.rows[*].toInvoice")).containsOnly(false);
        assertThat(num(ok(get("/api/tickets/page?customerId=" + customer + "&f=MINE"), null), "$.total")).as("yönetici kimseye atanmamış").isZero();
        assertThat(JsonPath.<Integer>read(ok(get("/api/tickets/summary"), null), "$.byStatus.COMPLETED")).isGreaterThanOrEqualTo(1);
        assertThat(open).isPositive();
    }

    @Test
    void faturaSatisAlisCekVeUrunListeleri() throws Exception {
        long customer = customer("Faturalı " + mark, "İstanbul");
        long sale = num(ok(post("/api/sales"), "{\"customerId\":" + customer + ",\"quote\":false,\"moveStock\":false,\"lines\":[{\"description\":\"Kurulum\",\"qty\":1,\"unitPrice\":1000,\"vatRate\":20}]}"), "$.sale.id");
        ok(post("/api/sales"), "{\"customerId\":" + customer + ",\"quote\":true,\"moveStock\":false,\"lines\":[{\"description\":\"Teklif\",\"qty\":1,\"unitPrice\":400,\"vatRate\":20}]}");
        // Satışlar: aşama sayıları ve tutar özetleri
        String sales = ok(get("/api/sales/page?customerId=" + customer), null);
        assertThat(num(sales, "$.total")).isEqualTo(2);
        assertThat(JsonPath.<List<Integer>>read(sales, "$.facets.stages[?(@.key=='teklif')].count")).containsExactly(1);
        assertThat(JsonPath.<List<Number>>read(sales, "$.facets.stages[?(@.key=='satis')].amount").get(0).doubleValue()).isEqualTo(1200);
        assertThat(num(ok(get("/api/sales/page?customerId=" + customer + "&f=teklif"), null), "$.total")).isEqualTo(1);

        // Faturalar: kalan borca göre süzgeç ve özet
        long invoice = num(ok(post("/api/sales/" + sale + "/invoice"), null), "$.invoiceId");
        assertThat(num(ok(get("/api/invoices/page?customerId=" + customer + "&f=taslak"), null), "$.total")).isEqualTo(1);
        ok(post("/api/invoices/" + invoice + "/issue"), null);
        String open = ok(get("/api/invoices/page?customerId=" + customer + "&f=acik"), null);
        assertThat(JsonPath.<Number>read(open, "$.rows[0].openAmount").doubleValue()).isEqualTo(1200);
        assertThat(JsonPath.<Number>read(open, "$.facets.stats.open").doubleValue()).isEqualTo(1200);
        assertThat(JsonPath.<List<Object>>read(open, "$.facets.months")).hasSize(1);
        ok(post("/api/customers/" + customer + "/payments"), "{\"amount\":1200,\"methodId\":" + definition("Havale/EFT") + ",\"date\":\"" + LocalDate.now() + "\",\"linkKind\":\"INVOICE\",\"linkId\":" + invoice + "}");
        assertThat(num(ok(get("/api/invoices/page?customerId=" + customer + "&f=acik"), null), "$.total")).isZero();
        assertThat(num(ok(get("/api/invoices/page?customerId=" + customer + "&f=odenen"), null), "$.total")).isEqualTo(1);
        assertThat(num(ok(get("/api/invoices/page?q=" + mark + "&sort=payable&desc=true"), null), "$.total")).isEqualTo(1);

        // Ürünler: biten ürün sayısı ve süzgeci
        long type = definition("Yedek parça");
        long product = num(ok(post("/api/products"), "{\"sku\":\"" + mark + "-U1\",\"name\":\"Ürün " + mark + "\",\"typeId\":" + type + ",\"unit\":\"Adet\",\"salePrice\":100,\"vatRate\":20,\"minStock\":2,\"maxStock\":5,\"active\":true}"), "$.id");
        String products = ok(get("/api/products/page?q=" + mark + "&f=biten"), null);
        assertThat(JsonPath.<List<Boolean>>read(products, "$.rows[*].low")).containsExactly(true);
        assertThat(JsonPath.<Integer>read(products, "$.facets.counts.biten")).isEqualTo(1);
        ok(post("/api/products/" + product + "/receive"), "{\"qty\":10,\"unitCost\":60}");
        assertThat(num(ok(get("/api/products/page?q=" + mark + "&f=biten"), null), "$.total")).isZero();
        assertThat(num(ok(get("/api/products/page?q=" + mark + "&group=tur"), null), "$.total")).isEqualTo(1);

        // Alışlar: kalan borç ve aylık toplam
        long supplier = num(ok(post("/api/suppliers"), "{\"title\":\"Tedarikçi " + mark + "\",\"paymentDays\":30,\"active\":true}"), "$.id");
        ok(post("/api/purchases"), "{\"supplierId\":" + supplier + ",\"no\":\"" + mark + "-A1\",\"docDate\":\"" + LocalDate.now() + "\",\"lines\":[{\"productId\":" + product + ",\"qty\":5,\"unitPrice\":80,\"vatRate\":20}]}");
        String purchases = ok(get("/api/purchases/page?supplierId=" + supplier + "&f=odenecek"), null);
        assertThat(JsonPath.<Number>read(purchases, "$.rows[0].openAmount").doubleValue()).isEqualTo(480);
        assertThat(JsonPath.<Number>read(purchases, "$.facets.stats.open").doubleValue()).isEqualTo(480);
        assertThat(num(ok(get("/api/purchases/page?q=" + mark + "-A1"), null), "$.total")).isEqualTo(1);

        // Çek ve senet: bekleyen toplamı
        ok(post("/api/cheques"), "{\"customerId\":" + customer + ",\"kind\":\"CHEQUE\",\"serialNo\":\"" + mark + "-CK\",\"amount\":750,\"receivedOn\":\"" + LocalDate.now() + "\",\"dueOn\":\"" + LocalDate.now().plusDays(20) + "\"}");
        String cheques = ok(get("/api/cheques/page?q=" + mark + "-CK&f=bekleyen"), null);
        assertThat(num(cheques, "$.total")).isEqualTo(1);
        assertThat(JsonPath.<Number>read(cheques, "$.facets.stats.waiting").doubleValue()).isEqualTo(750);
        assertThat(JsonPath.<List<String>>read(cheques, "$.rows[0].next")).contains("COLLECTED");
        // Teknisyen para listelerini göremez
        assertThat(send("usta", "TECHNICIAN", get("/api/invoices/page"), null).getStatus()).isEqualTo(403);
        assertThat(send("usta", "TECHNICIAN", get("/api/customers/page"), null).getStatus()).isEqualTo(403);
    }

    // ---- yardımcılar

    private long customer(String title, String city) throws Exception {
        return num(ok(post("/api/customers"), "{\"title\":\"" + title + "\",\"city\":\"" + city + "\",\"withholdingCode\":null,\"paymentDays\":30,\"active\":true}"), "$.id");
    }

    private String device(long customer, String tag, String more) {
        return "{\"customerId\":" + customer + ",\"brand\":\"Canon\",\"model\":\"iR 2630\",\"serialNo\":\"" + mark + "-" + tag + "\",\"color\":false,\"active\":true" + more + "}";
    }

    private long ticket(long customer, long device, Long technician, String priority) throws Exception {
        return num(ok(post("/api/tickets"), "{\"customerId\":" + customer + ",\"deviceId\":" + device + ",\"typeId\":" + definition("Arıza") + ",\"priority\":\"" + priority + "\",\"complaint\":\"Kağıt sıkıştırıyor\",\"technicianId\":" + technician + "}"), "$.id");
    }

    private long definition(String name) throws Exception {
        return ((Number) JsonPath.<List<Object>>read(ok(get("/api/lookup/definitions"), null), "$[?(@.name=='" + name + "')].id").get(0)).longValue();
    }

    private static long num(String json, String path) {
        return ((Number) JsonPath.read(json, path)).longValue();
    }

    private MockHttpServletResponse send(String who, String role, MockHttpServletRequestBuilder req, String json) throws Exception {
        req.with(user(who).roles(role)).with(csrf());
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return mvc.perform(req).andReturn().getResponse();
    }

    private static String body(MockHttpServletResponse r) throws Exception {
        String body = r.getContentAsString(StandardCharsets.UTF_8);
        assertThat(r.getStatus()).as(body).isEqualTo(200);
        return body;
    }

    private String ok(MockHttpServletRequestBuilder req, String json) throws Exception {
        return body(send("admin", "ADMIN", req, json));
    }
}
