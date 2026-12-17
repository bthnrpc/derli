package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.derli.security.AppUser;
import com.derli.security.AppUserRepository;
import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.time.LocalDate;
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

/** Gerçek PostgreSQL üzerinde uçtan uca iş akışları. */
@SpringBootTest(properties = "derli.admin-password=test-sifre-1")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class FlowTests {
    private static final AtomicInteger SEQ = new AtomicInteger();
    @Autowired MockMvc mvc;
    @Autowired AppUserRepository users;
    private int n;

    @BeforeEach
    void setUp() {
        n = SEQ.incrementAndGet();
        for (String name : new String[] {"tekin", "tuna"})
            if (users.findByUsername(name).isEmpty()) {
                AppUser u = new AppUser();
                u.setUsername(name);
                u.setFullName(name);
                u.setPasswordHash("x");
                u.setRole(AppUser.Role.TECHNICIAN);
                users.save(u);
            }
    }

    @Test
    void servistenCariyeZincir() throws Exception {
        long customer = customer("\"603\"");
        long device = device(customer, "null");
        long part = product("100.00");
        ok(send("admin", post("/api/products/" + part + "/receive"), "{\"qty\":10,\"unitCost\":60}"));
        long ticket = ticket(customer, device);
        ok(send("tekin", post("/api/tickets/" + ticket + "/parts"), "{\"productId\":" + part + ",\"qty\":2}"));
        ok(send("tekin", post("/api/tickets/" + ticket + "/work"), "{\"date\":\"" + LocalDate.now() + "\",\"minutes\":120}"));
        assertThat(num(get("/api/products?q=P" + n + "-"), "$[0].stockQty")).isEqualByComparingTo("8");

        complete(ticket);
        long inv = id(send("admin", post("/api/tickets/" + ticket + "/invoice"), "{}"), "$.invoiceId");
        // 2 saat x 750 + 2 x 100 = 1700; KDV 340; tevkifat 7/10 = 238; ödenecek 1802
        assertThat(num(get("/api/invoices/" + inv), "$.payable")).isEqualByComparingTo("1802");
        fails(422, send("admin", post("/api/tickets/" + ticket + "/invoice"), "{}"));

        ok(send("admin", post("/api/invoices/" + inv + "/issue"), "{}"));
        fails(422, send("admin", post("/api/invoices/" + inv + "/issue"), "{}"));
        assertThat(balance(customer)).isEqualByComparingTo("1802");
        // Servis parçası faturada ikinci kez stoktan düşmemeli
        assertThat(num(get("/api/products?q=P" + n + "-"), "$[0].stockQty")).isEqualByComparingTo("8");
        ok(send("admin", post("/api/customers/" + customer + "/payments"),
                "{\"amount\":802,\"methodId\":" + definition("Havale/EFT") + ",\"date\":\"" + LocalDate.now() + "\"}"));
        assertThat(balance(customer)).isEqualByComparingTo("1000");
        assertThat(num(get("/api/invoices/" + inv), "$.openAmount")).as("kısmen ödendi").isEqualByComparingTo("1000");
        assertThat((Integer) JsonPath.read(ok(send("admin", get("/api/customers/" + customer + "/given"), null)), "$.length()")).isEqualTo(2);

        // İptal cariyi ters kayıtla düzeltir ve servis yeniden faturalanabilir
        ok(send("admin", post("/api/invoices/" + inv + "/cancel"), "{}"));
        assertThat(balance(customer)).isEqualByComparingTo("-802");
        ok(send("admin", post("/api/tickets/" + ticket + "/invoice"), "{}"));
    }

    @Test
    void garantiliCihazFaturalanmaz() throws Exception {
        long customer = customer("null");
        long device = device(customer, "\"" + LocalDate.now() + "\"");
        long ticket = ticket(customer, device);
        ok(send("tekin", post("/api/tickets/" + ticket + "/work"), "{\"date\":\"" + LocalDate.now() + "\",\"minutes\":60}"));
        long part = product("10.00");
        ok(send("admin", post("/api/products/" + part + "/receive"), "{\"qty\":1,\"unitCost\":5}"));
        ok(send("tekin", post("/api/tickets/" + ticket + "/parts"), "{\"productId\":" + part + ",\"qty\":1}"));
        complete(ticket);
        fails(422, send("admin", post("/api/tickets/" + ticket + "/invoice"), "{}"));
        assertThat((String) JsonPath.read(ok(send("admin", get("/api/customers/" + customer + "/given"), null)), "$[0].source")).isEqualTo("FREE");
    }

    @Test
    void satisStokYetersizseHicbirSeyYazilmaz() throws Exception {
        long customer = customer("null");
        long p = product("50.00");
        ok(send("admin", post("/api/products/" + p + "/receive"), "{\"qty\":3,\"unitCost\":20}"));
        String sale = "{\"customerId\":" + customer + ",\"lines\":[{\"productId\":" + p + ",\"qty\":%d,\"unitPrice\":50}]}";
        long tooMany = id(send("admin", post("/api/invoices"), sale.formatted(5)), "$.id");
        fails(422, send("admin", post("/api/invoices/" + tooMany + "/issue"), "{}"));
        assertThat(balance(customer)).isEqualByComparingTo("0");

        long fine = id(send("admin", post("/api/invoices"), sale.formatted(2)), "$.id");
        ok(send("admin", post("/api/invoices/" + fine + "/issue"), "{}"));
        assertThat(balance(customer)).isEqualByComparingTo("120");
        ok(send("admin", post("/api/invoices/" + fine + "/cancel"), "{}"));
        assertThat(num(get("/api/products?q=P" + n + "-"), "$[0].stockQty")).isEqualByComparingTo("3");
        assertThat(num(get("/api/products?q=P" + n + "-"), "$[0].avgCost")).isEqualByComparingTo("20");
    }

    @Test
    void sozlesmeAyBasinaBirKezFaturalanir() throws Exception {
        long customer = customer("null");
        long device = device(customer, "null");
        LocalDate today = LocalDate.now();
        long contract = id(send("admin", post("/api/contracts"), """
                {"deviceId":%d,"startOn":"%s","endOn":"%s","monthlyFee":1000,"includedBw":3000,"includedColor":0,
                 "bwPrice":0.25,"colorPrice":0,"vatRate":20,"startBw":10000,"startColor":0,"coversLabor":true,"coversParts":true}
                """.formatted(device, today, today.plusYears(1))), "$.id");
        fails(422, send("admin", post("/api/devices/" + device + "/readings"), "{\"readOn\":\"" + today + "\",\"bw\":9000,\"color\":0}"));
        ok(send("admin", post("/api/devices/" + device + "/readings"), "{\"readOn\":\"" + today + "\",\"bw\":15000,\"color\":0}"));
        long inv = id(send("admin", post("/api/contracts/" + contract + "/bill"), "{}"), "$.invoiceId");
        // 1000 + (5000 - 3000) x 0,25 = 1500
        assertThat(num(get("/api/invoices/" + inv), "$.net")).isEqualByComparingTo("1500");
        fails(422, send("admin", post("/api/contracts/" + contract + "/bill"), "{}"));
        ok(send("admin", post("/api/invoices/" + inv + "/cancel"), "{}"));
        long again = id(send("admin", post("/api/contracts/" + contract + "/bill"), "{}"), "$.invoiceId");
        assertThat(num(get("/api/invoices/" + again), "$.net")).isEqualByComparingTo("1500");
    }

    @Test
    void karsiliksizCekBorcuGeriGetirir() throws Exception {
        long customer = customer("null");
        LocalDate today = LocalDate.now();
        long cheque = id(send("admin", post("/api/cheques"), """
                {"customerId":%d,"kind":"CHEQUE","serialNo":"A-1","amount":500,"receivedOn":"%s","dueOn":"%s"}
                """.formatted(customer, today, today.plusDays(30))), "$.id");
        assertThat(balance(customer)).isEqualByComparingTo("-500");
        ok(send("admin", put("/api/cheques/" + cheque + "/status"), "{\"status\":\"DEPOSITED\"}"));
        assertThat(balance(customer)).isEqualByComparingTo("-500");
        ok(send("admin", put("/api/cheques/" + cheque + "/status"), "{\"status\":\"BOUNCED\"}"));
        assertThat(balance(customer)).isEqualByComparingTo("0");
        ok(send("admin", put("/api/cheques/" + cheque + "/status"), "{\"status\":\"RETURNED\"}"));
        assertThat(balance(customer)).isEqualByComparingTo("0");
        fails(422, send("admin", put("/api/cheques/" + cheque + "/status"), "{\"status\":\"COLLECTED\"}"));
    }

    @Test
    void teknisyenFinansiVeBaskasininKaydiniGoremez() throws Exception {
        long customer = customer("null");
        long ticket = ticket(customer, device(customer, "null"));
        fails(403, send("tekin", get("/api/customers"), null));
        fails(403, send("tekin", get("/api/invoices"), null));
        fails(403, send("tekin", post("/api/tickets/" + ticket + "/invoice"), "{}"));
        fails(403, send("tuna", get("/api/tickets/" + ticket), null));
        assertThat((Object) JsonPath.read(ok(send("tekin", get("/api/dashboard"), null)), "$.office")).isNull();
    }

    @Test
    void girisVeOturum() throws Exception {
        assertThat(mvc.perform(get("/api/customers")).andReturn().getResponse().getStatus()).isEqualTo(401);
        var bad = mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"admin\",\"password\":\"yanlis\"}")).andReturn();
        assertThat(bad.getResponse().getStatus()).isEqualTo(401);
        var good = mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"admin\",\"password\":\"test-sifre-1\"}")).andReturn();
        assertThat(good.getResponse().getStatus()).isEqualTo(200);
        var session = (org.springframework.mock.web.MockHttpSession) good.getRequest().getSession(false);
        assertThat(mvc.perform(get("/api/auth/me").session(session)).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(mvc.perform(post("/api/customers").session(session).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andReturn().getResponse().getStatus()).as("CSRF olmadan yazılamaz").isEqualTo(403);
    }

    @Test
    void turkceAramaVeVergiNo() throws Exception {
        ok(send("admin", post("/api/customers"), "{\"title\":\"ÇINAR IŞIK Büro " + n + "\",\"taxNo\":\"4540536920\",\"paymentDays\":30,\"active\":true}"));
        assertThat((Integer) JsonPath.read(ok(send("admin", get("/api/customers?q=cinar isik"), null)), "$.length()")).isEqualTo(1);
        fails(422, send("admin", post("/api/customers"), "{\"title\":\"X\",\"taxNo\":\"4540536921\",\"paymentDays\":30,\"active\":true}"));
    }

    @Test
    void planKaydiSenaryoVeSurumCakismasi() throws Exception {
        String created = ok(send("admin", post("/api/plans"), "{\"name\":\"Plan " + n + "\"}"));
        long id = ((Number) JsonPath.read(created, "$.id")).longValue();
        String data = new tools.jackson.databind.ObjectMapper().writeValueAsString(JsonPath.read(created, "$.data"));
        String withItem = data.replace("\"items\":[]", "\"items\":[{\"key\":\"a\",\"name\":\"Modül\",\"team\":\"ekip-1\",\"after\":[],\"effort\":{\"analiz\":10,\"backend\":20},\"overrides\":{}}]");
        assertThat(withItem).isNotEqualTo(data);
        String finish = JsonPath.read(ok(send("admin", post("/api/plans/calculate"), withItem)), "$.finish");
        assertThat(finish).isNotNull();
        String body = "{\"version\":0,\"name\":\"Plan\",\"data\":" + withItem + "}";
        ok(send("admin", put("/api/plans/" + id), body));
        fails(409, send("admin", put("/api/plans/" + id), body)); // eski sürümle ikinci kayıt

        String copy = ok(send("admin", post("/api/plans/" + id + "/copy"), "{\"name\":\"Senaryo\"}"));
        assertThat(((Number) JsonPath.read(copy, "$.parentId")).longValue()).isEqualTo(id);
        assertThat((String) JsonPath.read(copy, "$.parentFinish")).isEqualTo(finish);
        fails(422, send("admin", post("/api/plans/calculate"), withItem.replace("\"after\":[\"analiz\"]", "\"after\":[\"test\"]")));
        fails(403, send("tekin", get("/api/plans"), null));
        ok(send("admin", post("/api/plans/" + id + "/archive"), "{}"));
        fails(404, send("admin", get("/api/plans/" + id), null));
    }

    @Test
    void detayliPlanKisilerVePlanlarArasiCakisma() throws Exception {
        long team = id(send("admin", post("/api/teams"), "{\"name\":\"Ekip " + n + "\"}"), "$.id");
        fails(409, send("admin", post("/api/teams"), "{\"name\":\"Ekip " + n + "\"}"));
        ok(send("admin", post("/api/people"), "{\"name\":\"Ahmet " + n + "\",\"annualLeaveDays\":14,\"skills\":[{\"teamId\":" + team + ",\"power\":0.8}],\"leaves\":[],\"active\":true}"));
        String all = ok(send("admin", get("/api/people"), null));
        long person = ((Number) ((java.util.List<?>) JsonPath.read(all, "$[?(@.name=='Ahmet " + n + "')].id")).getFirst()).longValue();
        String names = "";
        for (int i = 1; i <= 2; i++) {
            String created = ok(send("admin", post("/api/details"), "{\"name\":\"Detay " + n + "-" + i + "\"}"));
            long id = ((Number) JsonPath.read(created, "$.id")).longValue();
            String data = """
                    {"start":"%s","priority":"ORDER","maxCrew":1,"calendar":{"hoursPerManDay":8,"week":[8,8,8,8,8,0,0],"officialHolidays":false,"extraDaysOff":[],
                     "workedHolidays":[],"overtime":[],"weeklyLimitHours":45,"yearlyOvertimeLimit":270},
                     "stages":[{"key":"s","name":"İş","teamId":%d,"after":[],"params":{"decay":0.7,"risk":0,"overlap":0,"drag":0}}],
                     "people":[{"key":"p","personId":%d,"name":"eski ad","skills":[],"periods":[{"factor":1,"allocation":0.6}],"leaves":[],"annualLeaveDays":0}],
                     "groups":[],"items":[{"key":"i","name":"Paket","after":[],"people":[],"effort":{"s":10}}]}
                    """.formatted(LocalDate.now(), team, person);
            String saved = ok(send("admin", put("/api/details/" + id), "{\"version\":0,\"name\":\"Detay\",\"data\":" + data + "}"));
            assertThat((String) JsonPath.read(saved, "$.data.people[0].name")).as("ortak listeden güncellenir").isEqualTo("Ahmet " + n);
            assertThat(((Number) JsonPath.read(saved, "$.data.people[0].skills[0].power")).doubleValue()).isEqualTo(0.8);
            names = ok(send("admin", post("/api/details/" + id + "/calculate"), new tools.jackson.databind.ObjectMapper().writeValueAsString(JsonPath.read(saved, "$.data"))));
            assertThat((String) JsonPath.read(names, "$.finish")).isNotNull();
            assertThat(names.contains("başka planda")).as("iki planda toplam %120").isEqualTo(i == 2);
        }
        assertThat(names).contains("%120");
    }

    @Test
    void ayarlarVeStokUyarisi() throws Exception {
        long p = id(send("admin", post("/api/products"), "{\"sku\":\"W" + n + "-\",\"name\":\"Toner\",\"typeId\":" + definition("Yedek parça") + ",\"unit\":\"Adet\",\"salePrice\":1,\"vatRate\":20,\"maxStock\":0,\"active\":true}"), "$.id");
        ok(send("admin", post("/api/products/" + p + "/receive"), "{\"qty\":4,\"unitCost\":1}"));
        String list = "/api/products?q=W" + n + "-";
        assertThat((Boolean) JsonPath.read(ok(send("admin", get(list), null)), "$[0].low")).as("genel ayar 5").isTrue();
        String settings = ok(send("admin", get("/api/settings"), null));
        ok(send("admin", put("/api/settings"), settings.replaceAll("\"lowStockDefault\":[0-9.]+", "\"lowStockDefault\":3")));
        assertThat((Boolean) JsonPath.read(ok(send("admin", get(list), null)), "$[0].low")).isFalse();
        ok(send("admin", put("/api/settings"), settings));
        fails(403, send("tekin", get("/api/settings"), null));
    }

    @Test
    void tanimlarMusteriyeGoreDegisir() throws Exception {
        long type = id(send("admin", post("/api/definitions"), "{\"kind\":\"TICKET_TYPE\",\"name\":\"Keşif " + n + "\",\"behavior\":\"OTHER\",\"sort\":9,\"active\":true}"), "$.id");
        fails(409, send("admin", post("/api/definitions"), "{\"kind\":\"TICKET_TYPE\",\"name\":\"Keşif " + n + "\",\"sort\":9,\"active\":true}"));
        long customer = customer("null");
        ok(send("admin", post("/api/tickets"), "{\"customerId\":" + customer + ",\"typeId\":" + type + ",\"priority\":\"NORMAL\",\"complaint\":\"x\"}"));
        fails(422, send("admin", delete("/api/definitions/" + type), null)); // kullanılmış tanım silinmez
        fails(404, send("admin", post("/api/tickets"), "{\"customerId\":" + customer + ",\"typeId\":" + definition("Adet") + ",\"priority\":\"NORMAL\",\"complaint\":\"x\"}"));
        fails(403, send("tekin", post("/api/definitions"), "{\"kind\":\"UNIT\",\"name\":\"Koli\",\"sort\":1,\"active\":true}"));
    }

    // ---- yardımcılar

    private long definition(String name) throws Exception {
        java.util.List<?> ids = JsonPath.read(ok(send("admin", get("/api/lookup/definitions"), null)), "$[?(@.name=='" + name + "')].id");
        return ((Number) ids.getFirst()).longValue();
    }

    private long customer(String withholding) throws Exception {
        return id(send("admin", post("/api/customers"),
                "{\"title\":\"Müşteri " + n + "\",\"withholdingCode\":" + withholding + ",\"paymentDays\":30,\"active\":true}"), "$.id");
    }

    private long device(long customer, String warranty) throws Exception {
        return id(send("admin", post("/api/devices"), """
                {"customerId":%d,"brand":"Canon","model":"iR 2630","serialNo":"SN-%d","color":false,"warrantyUntil":%s,"active":true}
                """.formatted(customer, n, warranty)), "$.id");
    }

    private long product(String price) throws Exception {
        return id(send("admin", post("/api/products"), """
                {"sku":"P%d-","name":"Drum","typeId":%d,"unit":"Adet","salePrice":%s,"vatRate":20,"minStock":1,"maxStock":5,"active":true}
                """.formatted(n, definition("Yedek parça"), price)), "$.id");
    }

    private long ticket(long customer, long device) throws Exception {
        long tech = users.findByUsername("tekin").orElseThrow().getId();
        return id(send("admin", post("/api/tickets"), """
                {"customerId":%d,"deviceId":%d,"typeId":%d,"priority":"NORMAL","complaint":"Kağıt sıkıştırıyor","technicianId":%d}
                """.formatted(customer, device, definition("Arıza"), tech)), "$.id");
    }

    private void complete(long ticket) throws Exception {
        ok(send("tekin", put("/api/tickets/" + ticket + "/status"), "{\"status\":\"COMPLETED\",\"resolution\":\"Drum değişti\"}"));
    }

    private MockHttpServletResponse send(String who, MockHttpServletRequestBuilder req, String json) throws Exception {
        String role = who.equals("admin") ? "ADMIN" : "TECHNICIAN";
        req.with(user(who).roles(role)).with(csrf());
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return mvc.perform(req).andReturn().getResponse();
    }

    private static String ok(MockHttpServletResponse r) throws Exception {
        String body = r.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(r.getStatus()).as(body).isEqualTo(200);
        return body;
    }

    private static void fails(int status, MockHttpServletResponse r) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(status);
    }

    private static long id(MockHttpServletResponse r, String path) throws Exception {
        return ((Number) JsonPath.read(ok(r), path)).longValue();
    }

    private BigDecimal num(MockHttpServletRequestBuilder req, String path) throws Exception {
        return new BigDecimal(JsonPath.read(ok(send("admin", req, null)), path).toString());
    }

    private BigDecimal balance(long customer) throws Exception {
        return num(get("/api/customers/" + customer), "$.balance");
    }
}
