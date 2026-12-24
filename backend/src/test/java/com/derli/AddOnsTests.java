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
 * Mevcut uygulamalara eklenenler (24 Aralık 2026): uygulama içi özellik, iade faturası, tedarikçiye iade, fiyat listesi, masraf,
 * müşteri ve tedarikçi kartının bağlanması ile mahsup, sevk irsaliyesi.
 */
@SpringBootTest(properties = {"derli.admin-password=test-sifre-1"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AddOnsTests {
    private static final AtomicInteger SEQ = new AtomicInteger(1500);
    @Autowired MockMvc mvc;
    @Autowired AppUserRepository users;
    @Autowired JdbcClient jdbc;
    private int n;
    private final String today = LocalDate.now().toString();

    @BeforeEach
    void setUp() {
        n = SEQ.incrementAndGet();
    }

    @Test
    void iadeFaturasi() throws Exception {
        long customer = customer("İadeli");
        long product = product("IA", 100);
        ok("admin", post("/api/products/" + product + "/receive"), "{\"qty\":10,\"unitCost\":60,\"note\":\"Açılış\"}");
        // 4 adet satılır ve faturalanır: 400 + %20 = 480
        long sale = num(ok("admin", post("/api/sales"), "{\"customerId\":" + customer + ",\"quote\":false,\"moveStock\":true,\"lines\":[{\"productId\":" + product + ",\"qty\":4,\"unitPrice\":100,\"vatRate\":20}]}"), "$.sale.id");
        long invoice = num(ok("admin", post("/api/sales/" + sale + "/invoice"), null), "$.invoiceId");
        String draft = ok("admin", get("/api/invoices/" + invoice + "/returns"), null);
        long line = num(draft, "$.lines[0].lineId");
        assertThat(send("admin", post("/api/invoices/" + invoice + "/returns"), "{\"date\":\"" + today + "\",\"restock\":true,\"lines\":[{\"lineId\":" + line + ",\"qty\":1}]}").getStatus()).as("taslak faturaya iade yazılmaz").isEqualTo(422);
        ok("admin", post("/api/invoices/" + invoice + "/issue"), null);
        assertThat(balance(customer)).isEqualTo(480);
        assertThat(stock(product)).isEqualTo(6);

        // 1 adet iade, ürün stoğa döner: 100 + %20 = 120 alacak; fatura 360 açık kalır
        String view = ok("admin", post("/api/invoices/" + invoice + "/returns"), "{\"date\":\"" + today + "\",\"reason\":\"Arızalı çıktı\",\"restock\":true,\"lines\":[{\"lineId\":" + line + ",\"qty\":1}]}");
        assertThat(JsonPath.<String>read(view, "$.returns[0].no")).startsWith("IAD-");
        assertThat(JsonPath.<Number>read(view, "$.returns[0].total").doubleValue()).isEqualTo(120);
        assertThat(JsonPath.<Number>read(view, "$.lines[0].left").doubleValue()).isEqualTo(3);
        assertThat(balance(customer)).isEqualTo(360);
        assertThat(stock(product)).isEqualTo(7);
        assertThat(JsonPath.<Number>read(ok("admin", get("/api/invoices/" + invoice), null), "$.openAmount").doubleValue()).as("iade faturayı kapatır").isEqualTo(360);
        assertThat(JsonPath.<List<String>>read(ok("admin", get("/api/customers/" + customer + "/statement"), null), "$.rows[*].label")).contains("İade faturası");
        // Kalandan fazlası iade edilemez
        assertThat(send("admin", post("/api/invoices/" + invoice + "/returns"), "{\"date\":\"" + today + "\",\"restock\":false,\"lines\":[{\"lineId\":" + line + ",\"qty\":4}]}").getStatus()).isEqualTo(422);
        // İade iptal edilince borç ve stok eski haline döner
        long ret = num(view, "$.returns[0].id");
        ok("admin", post("/api/invoices/returns/" + ret + "/cancel"), null);
        assertThat(balance(customer)).isEqualTo(480);
        assertThat(stock(product)).isEqualTo(6);
        assertThat(send("admin", post("/api/invoices/returns/" + ret + "/cancel"), null).getStatus()).isEqualTo(422);
        // Fiyat farkı: ürün geri gelmez, 4 adet x 10 ₺ + KDV = 48 ₺ alacak; iade edilebilir adet ve stok değişmez
        assertThat(send("admin", post("/api/invoices/" + invoice + "/returns"), "{\"date\":\"" + today + "\",\"restock\":true,\"lines\":[{\"lineId\":" + line + ",\"qty\":4,\"priceDiff\":150}]}").getStatus()).as("fark birim fiyatı aşamaz").isEqualTo(422);
        String diff = ok("admin", post("/api/invoices/" + invoice + "/returns"), "{\"date\":\"" + today + "\",\"reason\":\"Sonradan indirim\",\"restock\":true,\"lines\":[{\"lineId\":" + line + ",\"qty\":4,\"priceDiff\":10}]}");
        assertThat(JsonPath.<Number>read(diff, "$.returns[0].total").doubleValue()).isEqualTo(48);
        assertThat(JsonPath.<Number>read(diff, "$.lines[0].left").doubleValue()).isEqualTo(4);
        assertThat(balance(customer)).isEqualTo(432);
        assertThat(stock(product)).isEqualTo(6);
    }

    @Test
    void tedarikciyeIadeVeMahsup() throws Exception {
        long supplier = num(ok("admin", post("/api/suppliers"), "{\"title\":\"İki Yönlü " + n + "\",\"paymentDays\":30,\"active\":true}"), "$.id");
        long product = product("TI", 100);
        String purchase = ok("admin", post("/api/purchases"), "{\"supplierId\":" + supplier + ",\"no\":\"TI-" + n + "\",\"docDate\":\"" + today + "\",\"lines\":[{\"productId\":" + product + ",\"qty\":10,\"unitPrice\":50,\"vatRate\":20}]}");
        long purchaseId = num(purchase, "$.purchase.id");
        long line = num(purchase, "$.lines[0].id");
        assertThat(supplierBalance(supplier)).isEqualTo(600);
        // 3 adet geri gönderilir: stoktan çıkar, borç 180 azalır
        String view = ok("admin", post("/api/purchases/" + purchaseId + "/returns"), "{\"date\":\"" + today + "\",\"reason\":\"Yanlış ürün\",\"lines\":[{\"lineId\":" + line + ",\"qty\":3}]}");
        assertThat(JsonPath.<String>read(view, "$.returns[0].no")).startsWith("AIA-");
        assertThat(stock(product)).isEqualTo(7);
        assertThat(supplierBalance(supplier)).isEqualTo(420);
        assertThat(send("admin", post("/api/purchases/" + purchaseId + "/returns"), "{\"date\":\"" + today + "\",\"lines\":[{\"lineId\":" + line + ",\"qty\":8}]}").getStatus()).as("kalandan fazla").isEqualTo(422);
        ok("admin", post("/api/purchases/returns/" + num(view, "$.returns[0].id") + "/cancel"), null);
        assertThat(stock(product)).isEqualTo(10);
        assertThat(supplierBalance(supplier)).isEqualTo(600);

        // Aynı firma müşterimiz de: kartlar bağlanır, karşılıklı borç mahsup edilir (kasa değişmez)
        long customer = customer("İki Yönlü");
        ok("admin", post("/api/sales"), "{\"customerId\":" + customer + ",\"quote\":false,\"moveStock\":false,\"done\":true,\"lines\":[{\"description\":\"Bakım\",\"qty\":1,\"unitPrice\":250,\"vatRate\":20}]}");
        assertThat(JsonPath.<Object>read(ok("admin", get("/api/partners/customer/" + customer), null), "$.supplierId")).isNull();
        ok("admin", put("/api/partners/supplier/" + supplier + "/customer?customerId=" + customer), null);
        String link = ok("admin", get("/api/partners/customer/" + customer), null);
        assertThat(JsonPath.<Number>read(link, "$.offsetable").doubleValue()).as("küçük olan kadar").isEqualTo(250);
        double cash = jdbc.sql("select coalesce(sum(amount), 0) from money_entry").query(Double.class).single();
        assertThat(send("admin", post("/api/partners/customer/" + customer + "/offset"), "{\"amount\":300,\"date\":\"" + today + "\"}").getStatus()).isEqualTo(422);
        ok("admin", post("/api/partners/customer/" + customer + "/offset"), "{\"amount\":250,\"date\":\"" + today + "\"}");
        assertThat(balance(customer)).isZero();
        assertThat(supplierBalance(supplier)).isEqualTo(350);
        assertThat(jdbc.sql("select coalesce(sum(amount), 0) from money_entry").query(Double.class).single()).isEqualTo(cash);
        // Müşteriden tedarikçi kartı açma: bağlı olan ikinci kez açılmaz
        assertThat(send("admin", post("/api/partners/customer/" + customer + "/supplier"), null).getStatus()).isEqualTo(422);
        long other = customer("Yeni Tedarikçi");
        assertThat(JsonPath.<String>read(ok("admin", post("/api/partners/customer/" + other + "/supplier"), null), "$.supplierTitle")).isEqualTo("Yeni Tedarikçi " + n);
    }

    @Test
    void fiyatListesiVeSevk() throws Exception {
        long customer = customer("Bayi");
        long product = product("FL", 200);
        try {
            assertThat(send("admin", get("/api/price-lists"), null).getStatus()).as("özellik kapalıyken").isEqualTo(403);
            assertThat(JsonPath.<List<Object>>read(ok("admin", get("/api/price-lists/prices?customerId=" + customer), null), "$.items")).isEmpty();
            ok("admin", put("/api/features/fiyat-listesi"), "{\"open\":true}");
            ok("admin", put("/api/features/sevk"), "{\"open\":true}");
            assertThat(JsonPath.<List<String>>read(ok("admin", get("/api/auth/me"), null), "$.features")).contains("fiyat-listesi", "sevk");

            // Bayi listesi: bütün ürünlerde %10 indirim, bu üründe 10 adet ve üstü 150 ₺
            String body = "{\"name\":\"Bayi " + n + "\",\"active\":true,\"items\":[{\"minQty\":0,\"discountPct\":10},{\"productId\":" + product + ",\"minQty\":10,\"fixedPrice\":150}]}";
            assertThat(send("admin", post("/api/price-lists"), body.replace("\"discountPct\":10", "\"discountPct\":10,\"fixedPrice\":5")).getStatus()).as("ya fiyat ya indirim").isEqualTo(422);
            long list = num(ok("admin", post("/api/price-lists"), body), "$.list.id");
            String prices = ok("admin", put("/api/price-lists/customer/" + customer + "?listId=" + list), null);
            assertThat(JsonPath.<String>read(prices, "$.listName")).isEqualTo("Bayi " + n);
            assertThat(JsonPath.<List<Object>>read(prices, "$.items")).hasSize(2);
            assertThat(send("admin", delete("/api/price-lists/" + list), null).getStatus()).as("müşteriye bağlı liste silinmez").isEqualTo(422);

            // Sevk: 5 adetlik satış iki irsaliyeyle teslim edilir
            String sale = ok("admin", post("/api/sales"), "{\"customerId\":" + customer + ",\"quote\":false,\"moveStock\":false,\"lines\":[{\"productId\":" + product + ",\"qty\":5,\"unitPrice\":180,\"vatRate\":20}]}");
            long saleId = num(sale, "$.sale.id"), line = num(sale, "$.lines[0].id");
            assertThat(JsonPath.<String>read(ok("admin", get("/api/sales/" + saleId + "/deliveries"), null), "$.state")).isEqualTo("NONE");
            String first = ok("admin", post("/api/sales/" + saleId + "/deliveries"), "{\"date\":\"" + today + "\",\"carrier\":\"Kendi aracımız\",\"lines\":[{\"lineId\":" + line + ",\"qty\":2}]}");
            assertThat(JsonPath.<String>read(first, "$.state")).isEqualTo("PARTIAL");
            assertThat(JsonPath.<String>read(first, "$.deliveries[0].no")).startsWith("IRS-");
            assertThat(send("admin", post("/api/sales/" + saleId + "/deliveries"), "{\"date\":\"" + today + "\",\"lines\":[{\"lineId\":" + line + ",\"qty\":4}]}").getStatus()).as("kalandan fazla").isEqualTo(422);
            String second = ok("admin", post("/api/sales/" + saleId + "/deliveries"), "{\"date\":\"" + today + "\",\"lines\":[{\"lineId\":" + line + ",\"qty\":3}]}");
            assertThat(JsonPath.<String>read(second, "$.state")).isEqualTo("FULL");
            assertThat(JsonPath.<String>read(ok("admin", post("/api/sales/deliveries/" + num(second, "$.deliveries[0].id") + "/cancel"), null), "$.state")).isEqualTo("PARTIAL");
        } finally {
            jdbc.sql("update customer set price_list_id = null where id = :c").param("c", customer).update();
            ok("admin", put("/api/features/fiyat-listesi"), "{\"open\":false}");
            ok("admin", put("/api/features/sevk"), "{\"open\":false}");
        }
    }

    @Test
    void masrafOnaylanirVeOdenir() throws Exception {
        String calisan = "masrafci" + n;
        AppUser u = new AppUser();
        u.setUsername(calisan);
        u.setFullName("Masrafçı " + n);
        u.setPasswordHash("x");
        u.setRole(AppUser.Role.USER);
        u.setAccessRoleId(TestRoles.id(jdbc, "Proje çalışanı"));
        Long userId = users.save(u).getId();
        jdbc.sql("insert into person (name, annual_leave_days, skills, active, user_id) values (:n, 14, '[]', true, :u)").param("n", "Masrafçı " + n).param("u", userId).update();
        long budget = num(ok("admin", post("/api/budgets"), "{\"name\":\"Seyahat " + n + "\",\"fromDay\":\"2026-01-01\",\"toDay\":\"2027-12-31\",\"amount\":5000,\"active\":true}"), "$.budget.id");
        long type = definition("Masraf talebi"), fuel = definition("Yakıt ve yol"), method = definition("Havale/EFT");
        assertThat(JsonPath.<List<String>>read(ok(calisan, get("/api/requests/options"), null), "$.expenseTypes[*].name")).contains("Yakıt ve yol");
        String body = "{\"typeId\":" + type + ",\"title\":\"Ankara yol masrafı\",\"amount\":800,\"expenseTypeId\":" + fuel + ",\"spentOn\":\"" + today + "\",\"budgetId\":" + budget + "}";
        assertThat(send(calisan, post("/api/requests"), body.replace(",\"expenseTypeId\":" + fuel, "")).getStatus()).as("masrafın türü şart").isEqualTo(422);
        long request = num(ok(calisan, post("/api/requests"), body), "$.request.id");
        assertThat(send("admin", post("/api/requests/" + request + "/pay"), "{\"methodId\":" + method + ",\"date\":\"" + today + "\"}").getStatus()).as("onaylanmadan ödenmez").isEqualTo(422);
        // Amiri olmadığı için yönetici onaylar; bütçe sahibi de yok, tek adım
        ok("admin", post("/api/requests/" + request + "/approve"), "{}");
        String approved = ok("admin", get("/api/requests/" + request), null);
        assertThat(JsonPath.<Boolean>read(approved, "$.canPay")).isTrue();
        assertThat(JsonPath.<String>read(approved, "$.expenseTypeName")).isEqualTo("Yakıt ve yol");
        assertThat(budget(budget, "reserved")).isEqualTo(800);
        assertThat(send(calisan, post("/api/requests/" + request + "/pay"), "{\"methodId\":" + method + ",\"date\":\"" + today + "\"}").getStatus()).as("çalışan kendine ödeyemez").isEqualTo(422);
        double cash = jdbc.sql("select coalesce(sum(amount), 0) from money_entry").query(Double.class).single();
        String paid = ok("admin", post("/api/requests/" + request + "/pay"), "{\"methodId\":" + method + ",\"date\":\"" + today + "\"}");
        assertThat(JsonPath.<String>read(paid, "$.request.status")).isEqualTo("DONE");
        assertThat(jdbc.sql("select coalesce(sum(amount), 0) from money_entry").query(Double.class).single()).as("para kasadan çıkar").isEqualTo(cash - 800);
        assertThat(budget(budget, "spent")).isEqualTo(800);
        assertThat(budget(budget, "reserved")).isZero();
        String earnings = ok("admin", get("/api/reports/earnings?from=" + today + "&to=" + today), null);
        assertThat(JsonPath.<List<String>>read(earnings, "$.expenses[*].name")).contains("Yakıt ve yol");
    }

    // ---- yardımcılar

    private long customer(String title) throws Exception {
        return num(ok("admin", post("/api/customers"), "{\"title\":\"" + title + " " + n + "\",\"withholdingCode\":null,\"paymentDays\":30,\"active\":true}"), "$.id");
    }

    private long product(String tag, int price) throws Exception {
        return num(ok("admin", post("/api/products"), "{\"sku\":\"" + tag + n + "\",\"name\":\"Ürün " + tag + n + "\",\"typeId\":" + definition("Yedek parça") + ",\"unit\":\"Adet\",\"salePrice\":" + price + ",\"vatRate\":20,\"maxStock\":0,\"active\":true}"), "$.id");
    }

    private double balance(long customer) throws Exception {
        return JsonPath.<Number>read(ok("admin", get("/api/customers/" + customer), null), "$.balance").doubleValue();
    }

    private double supplierBalance(long supplier) throws Exception {
        return JsonPath.<Number>read(ok("admin", get("/api/suppliers/" + supplier), null), "$.balance").doubleValue();
    }

    private double stock(long product) throws Exception {
        return JsonPath.<Number>read(ok("admin", get("/api/products/" + product), null), "$.stockQty").doubleValue();
    }

    private double budget(long id, String field) throws Exception {
        return JsonPath.<Number>read(ok("admin", get("/api/budgets/" + id), null), "$.budget." + field).doubleValue();
    }

    private long definition(String name) throws Exception {
        return ((Number) JsonPath.<List<Object>>read(ok("admin", get("/api/lookup/definitions"), null), "$[?(@.name=='" + name + "')].id").get(0)).longValue();
    }

    private static long num(String json, String path) {
        return ((Number) JsonPath.read(json, path)).longValue();
    }

    private MockHttpServletResponse send(String who, MockHttpServletRequestBuilder req, String json) throws Exception {
        String role = who.equals("admin") ? "ADMIN" : users.findByUsername(who).orElseThrow().getRole().name();
        req.with(user(who).roles(role)).with(csrf());
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return mvc.perform(req).andReturn().getResponse();
    }

    private String ok(String who, MockHttpServletRequestBuilder req, String json) throws Exception {
        MockHttpServletResponse r = send(who, req, json);
        String body = r.getContentAsString(StandardCharsets.UTF_8);
        assertThat(r.getStatus()).as(body).isEqualTo(200);
        return body;
    }
}
