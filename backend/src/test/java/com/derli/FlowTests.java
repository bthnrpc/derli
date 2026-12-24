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
@SpringBootTest(properties = {"derli.admin-password=test-sifre-1", "derli.files-dir=build/test-files"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class FlowTests {
    private static final AtomicInteger SEQ = new AtomicInteger();
    @Autowired MockMvc mvc;
    @Autowired org.springframework.jdbc.core.simple.JdbcClient jdbc;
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
                u.setRole(AppUser.Role.USER);
                u.setAccessRoleId(TestRoles.id(jdbc, "Saha"));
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
        ok(send("admin", post("/api/people"), "{\"name\":\"Ahmet " + n + "\",\"annualLeaveDays\":14,\"skills\":[{\"teamId\":" + team + ",\"power\":0.8}],\"active\":true}"));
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

    @Test
    void isTakibi() throws Exception {
        long tekin = users.findByUsername("tekin").orElseThrow().getId();
        long project = id(send("admin", post("/api/projects"), "{\"key\":\"P" + n + "\",\"name\":\"Proje\",\"memberIds\":[" + tekin + "]}"), "$.id");
        String type = String.valueOf(definition("Görev"));
        String body = "{\"projectId\":" + project + ",\"title\":\"%s\",\"typeId\":" + type + ",\"priority\":\"NORMAL\",\"progress\":0,\"labels\":[\"a\"],\"assigneeId\":%s,\"parentId\":%s}";
        long first = id(send("admin", post("/api/tasks"), body.formatted("Birinci", tekin, null)), "$.id");
        long second = id(send("tekin", post("/api/tasks"), body.formatted("İkinci", null, null)), "$.id");
        fails(403, send("tuna", get("/api/tasks/" + first), null)); // üye değil
        fails(403, send("tuna", get("/api/projects/" + project), null));
        assertThat(ok(send("tekin", get("/api/notifications"), null))).contains("Size atandı: P" + n + "-1");

        ok(send("tekin", post("/api/tasks/" + first + "/links"), "{\"otherId\":" + second + ",\"kind\":\"BLOCKS\"}"));
        fails(422, send("tekin", post("/api/tasks/" + second + "/links"), "{\"otherId\":" + first + ",\"kind\":\"BLOCKS\"}")); // döngü
        String detail = ok(send("admin", get("/api/tasks/" + second), null));
        assertThat((Boolean) JsonPath.read(detail, "$.task.blocked")).isTrue();
        long done = ((Number) ((java.util.List<?>) JsonPath.read(detail, "$.statuses[?(@.category=='DONE')].id")).getFirst()).longValue();
        fails(422, send("tekin", put("/api/tasks/" + second + "/move"), "{\"statusId\":" + done + "}"));
        ok(send("tekin", put("/api/tasks/" + first + "/move"), "{\"statusId\":" + done + "}"));
        ok(send("tekin", put("/api/tasks/" + second + "/move"), "{\"statusId\":" + done + "}"));
        assertThat(num(get("/api/projects/" + project), "$.summary.progress.actual")).isEqualByComparingTo("1");

        long child = id(send("admin", post("/api/tasks"), body.formatted("Alt", null, second)), "$.id");
        fails(409, send("admin", put("/api/tasks/" + child), body.formatted("Alt", null, second).replace("{\"projectId\"", "{\"version\":99,\"statusId\":" + done + ",\"projectId\"")));
        ok(send("admin", post("/api/comments/TASK/" + child), "{\"body\":\"@tekin bakar mısın, @tuna sen de\"}"));
        assertThat(ok(send("tekin", get("/api/notifications"), null))).contains("sizden bahsetti");
        assertThat(ok(send("tuna", get("/api/notifications"), null))).doesNotContain("sizden bahsetti"); // projeyi göremez
        ok(send("tekin", post("/api/tasks/" + child + "/work"), "{\"date\":\"" + LocalDate.now() + "\",\"minutes\":30}"));
        fails(422, send("admin", delete("/api/tasks/" + child), null)); // süre girilmiş

        // Bakıma devir: bitmemiş iş taşınır, proje kapanır
        long care = id(send("admin", post("/api/projects/" + project + "/maintenance"), "{\"key\":\"B" + n + "\",\"name\":\"Bakım\"}"), "$.id");
        assertThat((String) JsonPath.read(ok(send("admin", get("/api/tasks/" + child), null)), "$.task.code")).isEqualTo("B" + n + "-1");
        assertThat((String) JsonPath.read(ok(send("admin", get("/api/projects/" + project), null)), "$.summary.project.status")).isEqualTo("DONE");
        assertThat((Integer) JsonPath.read(ok(send("admin", get("/api/tasks?projectId=" + care), null)), "$.length()")).isEqualTo(1);
    }

    @Test
    void dosyaYalnizcaGorenlereAcilir() throws Exception {
        long ticket = ticket(customer("null"), device(id(send("admin", get("/api/customers?q=Müşteri " + n), null), "$[0].id"), "null"));
        var file = new org.springframework.mock.web.MockMultipartFile("file", "../../foto.svg", "image/svg+xml", "<svg/>".getBytes());
        ok(mvc.perform(multipart("/api/files/TICKET/" + ticket).file(file).with(user("tekin").roles("TECHNICIAN")).with(csrf())).andReturn().getResponse());
        String list = ok(send("admin", get("/api/files/TICKET/" + ticket), null));
        assertThat((String) JsonPath.read(list, "$[0].name")).isEqualTo("foto.svg");
        long id = ((Number) JsonPath.read(list, "$[0].id")).longValue();
        var r = send("tekin", get("/api/files/" + id), null);
        assertThat(r.getStatus()).isEqualTo(200);
        assertThat(r.getHeader("Content-Disposition")).startsWith("attachment"); // SVG tarayıcıda açılmaz
        fails(403, send("tuna", get("/api/files/" + id), null));
        fails(403, send("tuna", delete("/api/files/" + id), null));
        ok(send("admin", delete("/api/files/" + id), null));
        fails(404, send("admin", get("/api/files/" + id), null));
    }

    @Test
    void planIslereDokulur() throws Exception {
        long team = id(send("admin", post("/api/teams"), "{\"name\":\"Döküm " + n + "\"}"), "$.id");
        String worker = "{\"name\":\"Plancı " + n + "\",\"annualLeaveDays\":0,\"skills\":[{\"teamId\":" + team + ",\"power\":1}],\"active\":true,\"userId\":";
        long person = id(send("admin", post("/api/people"), worker + "null}"), "$.id");
        String created = ok(send("admin", post("/api/details"), "{\"name\":\"Plan " + n + "\"}"));
        long plan = ((Number) JsonPath.read(created, "$.id")).longValue();
        String data = """
                {"start":"%s","priority":"ORDER","maxCrew":1,"calendar":{"hoursPerManDay":8,"week":[8,8,8,8,8,8,8],"officialHolidays":false,"extraDaysOff":[],"workedHolidays":[],"overtime":[],
                 "weeklyLimitHours":45,"yearlyOvertimeLimit":270},"stages":[{"key":"a","name":"Analiz","teamId":%d,"after":[],"params":{"decay":1,"risk":0,"overlap":0,"drag":0}},
                 {"key":"y","name":"Yazılım","teamId":%d,"after":["a"],"params":{"decay":1,"risk":0,"overlap":0,"drag":0}}],
                 "people":[{"key":"p","personId":%d,"name":"x","skills":[{"teamId":%d,"power":1}],"periods":[{"factor":1,"allocation":1}],"leaves":[],"annualLeaveDays":0}],"groups":[{"key":"f","name":"Faz","after":[]}],
                 "items":[{"key":"i1","group":"f","name":"Paket 1","after":[],"people":[],"effort":{"a":2,"y":3}},{"key":"i2","group":"f","name":"Paket 2","after":["i1"],"people":[],"effort":{"y":%d}}]}
                """;
        ok(send("admin", put("/api/details/" + plan), "{\"version\":0,\"name\":\"P\",\"data\":" + data.formatted(LocalDate.now(), team, team, person, team, 4) + "}"));
        String project = ok(send("admin", post("/api/projects"), "{\"key\":\"D" + n + "\",\"name\":\"Dökülen\",\"planId\":" + plan + ",\"memberIds\":[]}"));
        assertThat((Integer) JsonPath.read(project, "$.plan.created")).isEqualTo(5); // 2 paket + 3 aşama
        long id = ((Number) JsonPath.read(project, "$.id")).longValue();
        String tasks = ok(send("admin", get("/api/tasks?projectId=" + id), null));
        assertThat((java.util.List<?>) JsonPath.read(tasks, "$[?(@.title=='Paket 1: Yazılım' && @.blocked==true)]")).hasSize(1);
        assertThat((java.util.List<?>) JsonPath.read(tasks, "$[?(@.title=='Paket 2' && @.blocked==true)]")).hasSize(1);
        fails(422, send("admin", post("/api/projects"), "{\"key\":\"E" + n + "\",\"name\":\"x\",\"planId\":" + plan + ",\"memberIds\":[]}"));
        // Plan değişince iş çoğalmaz, tarihler yenilenir
        ok(send("admin", put("/api/details/" + plan), "{\"version\":1,\"name\":\"P\",\"data\":" + data.formatted(LocalDate.now(), team, team, person, team, 9) + "}"));
        String again = ok(send("admin", post("/api/projects/" + id + "/sync-plan"), "{}"));
        assertThat((Integer) JsonPath.read(again, "$.created")).isZero();
        assertThat((Integer) JsonPath.read(again, "$.updated")).isEqualTo(2);
        // Kişiye sonradan giriş hesabı bağlanınca plandaki işler ona geçer ve projeyi görebilir
        fails(403, send("tekin", get("/api/projects/" + id), null));
        ok(send("admin", put("/api/people/" + person), worker + users.findByUsername("tekin").orElseThrow().getId() + "}"));
        ok(send("admin", post("/api/projects/" + id + "/sync-plan"), "{}"));
        assertThat((java.util.List<?>) JsonPath.read(ok(send("tekin", get("/api/tasks?mine=true"), null)), "$[?(@.projectId==" + id + ")]")).hasSize(3);
    }

    @Test
    void alisStogaVeBorcaIslerIptalGeriAlir() throws Exception {
        long p = product("100.00");
        ok(send("admin", post("/api/products/" + p + "/receive"), "{\"qty\":10,\"unitCost\":60}"));
        long supplier = id(send("admin", post("/api/suppliers"), "{\"title\":\"Tedarikçi " + n + "\",\"paymentDays\":30,\"active\":true}"), "$.id");
        String body = "{\"supplierId\":" + supplier + ",\"no\":\"A-1\",\"docDate\":\"" + LocalDate.now() + "\",\"lines\":[{\"productId\":" + p + ",\"qty\":10,\"unitPrice\":80,\"vatRate\":20},"
                + "{\"expenseTypeId\":" + definition("Kira") + ",\"qty\":1,\"unitPrice\":500,\"vatRate\":20}]}";
        long id = id(send("admin", post("/api/purchases"), body), "$.purchase.id");
        fails(409, send("admin", post("/api/purchases"), body)); // aynı fatura iki kez girilmez
        String list = "/api/products?q=P" + n + "-";
        assertThat(num(get(list), "$[0].stockQty")).isEqualByComparingTo("20");
        assertThat(num(get(list), "$[0].avgCost")).isEqualByComparingTo("70");
        assertThat(num(get("/api/suppliers/" + supplier), "$.balance")).isEqualByComparingTo("1560"); // (800 + 500) x 1,2
        ok(send("admin", post("/api/suppliers/" + supplier + "/payments"), "{\"amount\":560,\"methodId\":" + definition("Nakit") + ",\"date\":\"" + LocalDate.now() + "\"}"));
        assertThat(num(get("/api/purchases/" + id), "$.purchase.openAmount")).isEqualByComparingTo("1000");
        String today = LocalDate.now().toString();
        assertThat(num(get("/api/reports/earnings?from=" + today + "&to=" + today), "$.months[0].expense")).isGreaterThanOrEqualTo(new BigDecimal("500"));
        ok(send("admin", post("/api/purchases/" + id + "/cancel"), "{}"));
        assertThat(num(get(list), "$[0].stockQty")).isEqualByComparingTo("10");
        assertThat(num(get(list), "$[0].avgCost")).isEqualByComparingTo("60");
        assertThat(num(get("/api/suppliers/" + supplier), "$.balance")).isEqualByComparingTo("-560");
        fails(422, send("admin", post("/api/purchases/" + id + "/cancel"), "{}"));
        fails(403, send("tekin", get("/api/purchases"), null));
    }

    @Test
    void kazancMaliyetiDuser() throws Exception {
        long customer = customer("null"), p = product("100.00");
        ok(send("admin", post("/api/products/" + p + "/receive"), "{\"qty\":5,\"unitCost\":60}"));
        long inv = id(send("admin", post("/api/invoices"), "{\"customerId\":" + customer + ",\"lines\":[{\"productId\":" + p + ",\"qty\":2,\"unitPrice\":100}]}"), "$.id");
        ok(send("admin", post("/api/invoices/" + inv + "/issue"), "{}"));
        String r = ok(send("admin", get("/api/reports/earnings?from=" + LocalDate.now() + "&to=" + LocalDate.now()), null));
        java.util.List<Number> profit = JsonPath.read(r, "$.customers[?(@.name=='Müşteri " + n + "')].profit");
        assertThat(profit.getFirst().doubleValue()).isEqualTo(80); // 200 - 2 x 60
    }

    @Test
    void eFaturaVeMuhasebeAktarimi() throws Exception {
        String settings = ok(send("admin", get("/api/settings"), null));
        long customer = id(send("admin", post("/api/customers"), "{\"title\":\"Resmî " + n + "\",\"taxNo\":\"4540536920\",\"paymentDays\":10,\"active\":true}"), "$.id"), p = product("50.00");
        ok(send("admin", post("/api/products/" + p + "/receive"), "{\"qty\":5,\"unitCost\":1}"));
        long inv = id(send("admin", post("/api/invoices"), "{\"customerId\":" + customer + ",\"lines\":[{\"productId\":" + p + ",\"qty\":1,\"unitPrice\":50}]}"), "$.id");
        ok(send("admin", post("/api/invoices/" + inv + "/issue"), "{}"));
        fails(422, send("admin", get("/api/einvoice/" + inv + "/xml"), null)); // adres ve firma bilgisi eksik
        ok(send("admin", put("/api/settings"), settings.replace("\"companyName\":\"\"", "\"companyName\":\"Derli Deneme\"").replace("\"taxNo\":\"\"", "\"taxNo\":\"4540536920\"").replace("\"address\":\"\"", "\"address\":\"Cad. 1\"")
                .replace("\"district\":\"\"", "\"district\":\"Şişli\"").replace("\"city\":\"\"", "\"city\":\"İstanbul\"")));
        ok(send("admin", put("/api/customers/" + customer), "{\"title\":\"Resmî " + n + "\",\"taxNo\":\"4540536920\",\"taxOffice\":\"Şişli\",\"address\":\"Sok. 2\",\"district\":\"Şişli\",\"city\":\"İstanbul\",\"paymentDays\":10,\"active\":true}"));
        String xml = ok(send("admin", get("/api/einvoice/" + inv + "/xml"), null));
        assertThat(xml).contains("<cbc:PayableAmount currencyID=\"TRY\">60.00</cbc:PayableAmount>");
        assertThat(ok(send("admin", get("/api/einvoice/" + inv + "/xml"), null))).as("resmî numara ve kimlik değişmez").isEqualTo(xml);
        fails(422, send("admin", post("/api/einvoice/" + inv + "/send"), "{}")); // entegratör yok
        String range = "from=" + LocalDate.now() + "&to=" + LocalDate.now();
        assertThat(send("admin", get("/api/accounting/export?format=excel&" + range), null).getStatus()).isEqualTo(200);
        fails(422, send("admin", get("/api/accounting/export?format=logo&" + range), null)); // muhasebe kodları eksik
        assertThat(ok(send("admin", get("/api/accounting/preview?" + range), null))).contains("Resmî " + n);
        ok(send("admin", put("/api/settings"), settings));
    }

    @Test
    void girisCikisIzinVePuantaj() throws Exception {
        long user = users.findByUsername("tuna").orElseThrow().getId();
        fails(422, send("tuna", post("/api/staff/clock"), "{}")); // çalışan kaydı yok
        long person = id(send("admin", post("/api/people"), "{\"name\":\"Tuna " + n + "\",\"annualLeaveDays\":14,\"skills\":[],\"active\":true,\"userId\":" + user + "}"), "$.id");
        fails(422, send("admin", post("/api/people"), "{\"name\":\"Kopya\",\"annualLeaveDays\":14,\"skills\":[],\"active\":true,\"userId\":" + user + "}"));
        assertThat((Object) JsonPath.read(ok(send("tuna", post("/api/staff/clock"), "{}")), "$.open")).isNotNull();
        fails(403, send("tekin", get("/api/staff/entries?personId=" + person + "&month=2026-03"), null));
        fails(403, send("tuna", post("/api/staff/entries"), "{\"personId\":" + person + ",\"day\":\"2026-03-02\",\"start\":\"09:00\",\"end\":\"18:00\",\"breakMinutes\":60}"));
        for (int d = 2; d <= 6; d++) // 5 gün x 10 saat
            ok(send("admin", post("/api/staff/entries"), "{\"personId\":" + person + ",\"day\":\"2026-03-0" + d + "\",\"start\":\"08:00\",\"end\":\"19:00\",\"breakMinutes\":60}"));
        fails(422, send("admin", post("/api/staff/entries"), "{\"personId\":" + person + ",\"day\":\"2026-03-02\",\"start\":\"18:00\",\"end\":\"20:00\",\"breakMinutes\":0}")); // çakışır
        // Gece vardiyası ertesi güne taşar
        ok(send("admin", post("/api/staff/entries"), "{\"personId\":" + person + ",\"day\":\"2026-03-09\",\"start\":\"22:00\",\"end\":\"06:00\",\"breakMinutes\":0}"));
        String sheet = "/api/staff/month/2026-03?personId=" + person;
        assertThat(num(get(sheet), "$.people[0].totals.overtime")).isEqualByComparingTo("5");
        assertThat(num(get(sheet), "$.people[0].totals.extra")).isEqualByComparingTo("5");
        assertThat(num(get(sheet), "$.people[0].totals.worked")).isEqualByComparingTo("58");

        assertThat(num(get(sheet), "$.workDays")).as("Mart 2026: 22 hafta içi, 20 Mart bayram; arife yarım gün").isEqualByComparingTo("21");
        assertThat(num(get(sheet), "$.workHours")).isEqualByComparingTo("164");

        assertThat(num(get("/api/staff/year/2026"), "$[2].workHours")).isEqualByComparingTo("164");
        fails(403, send("tuna", put("/api/staff/rules"), ok(send("admin", get("/api/staff/rules"), null))));
        ok(send("admin", put("/api/staff/rules"), ok(send("admin", get("/api/staff/rules"), null)))); // okunan düzen aynen kaydedilebilir

        // Çalışan ister, ofis onaylar; onaylanan izin ortak çalışan listesine (ve planlara) yansır
        ok(send("tuna", post("/api/staff/leaves"), "{\"typeId\":" + definition("Yıllık izin") + ",\"fromDay\":\"2026-03-16\",\"toDay\":\"2026-03-18\",\"halfDay\":false}"));
        fails(422, send("tuna", post("/api/staff/leaves"), "{\"typeId\":" + definition("Rapor") + ",\"fromDay\":\"2026-03-18\",\"toDay\":\"2026-03-18\",\"halfDay\":false}"));
        long leave = id(send("admin", get("/api/staff/leaves?personId=" + person), null), "$[0].id");
        fails(403, send("tuna", post("/api/staff/leaves/" + leave + "/approve"), "{}"));
        ok(send("admin", post("/api/staff/leaves/" + leave + "/approve"), "{}"));
        assertThat(num(get(sheet), "$.people[0].leaveLeft")).isEqualByComparingTo("11");
        assertThat((java.util.List<?>) JsonPath.read(ok(send("admin", get("/api/people"), null)), "$[?(@.id==" + person + ")].leaves[0].from")).first().isEqualTo("2026-03-16");
    }

    @Test
    void atolyeKabuldenTeslimeKadar() throws Exception {
        long customer = customer("null");
        String open = "{\"customerId\":" + customer + ",\"typeId\":" + definition("Arıza") + ",\"priority\":\"NORMAL\",\"complaint\":\"Kağıt sıkışıyor\",\"technicianId\":" + users.findByUsername("tekin").orElseThrow().getId() + ",\"workshop\":{\"place\":\"CARRY_IN\"%s}}";
        fails(422, send("admin", post("/api/tickets"), open.formatted(""))); // hangi cihaz belli değil
        long t = id(send("admin", post("/api/tickets"), open.formatted(",\"itemName\":\"HP 1020\",\"accessories\":\"Güç kablosu\",\"shelf\":\"A3\",\"loaner\":\"Yedek Canon\"")), "$.id");
        String at = "/api/tickets/" + t;
        assertThat((String) JsonPath.read(ok(send("tekin", get(at), null)), "$.ticket.custody")).isEqualTo("WORKSHOP");
        fails(403, send("tekin", put(at + "/quote"), "{\"status\":\"WAITING\",\"amount\":500}"));
        ok(send("admin", put(at + "/quote"), "{\"status\":\"WAITING\",\"amount\":500}"));
        ok(send("admin", put(at + "/quote"), "{\"status\":\"APPROVED\",\"amount\":500}"));
        fails(422, send("tekin", post(at + "/custody"), "{\"to\":\"EXTERNAL\"}")); // nereye?
        ok(send("tekin", post(at + "/custody"), "{\"to\":\"EXTERNAL\",\"note\":\"Yetkili servis\"}"));
        ok(send("tekin", post(at + "/custody"), "{\"to\":\"WORKSHOP\"}"));
        fails(422, send("tekin", post(at + "/custody"), "{\"to\":\"DELIVERED\",\"note\":\"Ali\"}")); // iş bitmedi
        ok(send("tekin", put(at + "/status"), "{\"status\":\"COMPLETED\",\"resolution\":\"Lastik değişti\"}"));
        fails(422, send("tekin", post(at + "/custody"), "{\"to\":\"DELIVERED\",\"note\":\"Ali\"}")); // yedek cihaz dönmedi
        ok(send("tekin", put(at + "/workshop"), "{\"itemName\":\"HP 1020\",\"loaner\":\"Yedek Canon\",\"loanerReturned\":true}"));
        ok(send("tekin", post(at + "/custody"), "{\"to\":\"DELIVERED\",\"note\":\"Ali\"}"));
        fails(422, send("tekin", post(at + "/custody"), "{\"to\":\"DELIVERED\",\"note\":\"Ali\"}"));
        // Yerinde başlayan iş atölyeye alınabilir
        long site = ticket(customer, device(customer, "null"));
        ok(send("admin", post("/api/tickets/" + site + "/custody"), "{\"to\":\"WORKSHOP\"}"));
        assertThat((String) JsonPath.read(ok(send("admin", get("/api/tickets/" + site), null)), "$.ticket.place")).isEqualTo("PICKUP");
    }

    @Test
    void sablondanProje() throws Exception {
        long tekin = users.findByUsername("tekin").orElseThrow().getId();
        String list = ok(send("admin", get("/api/templates"), null));
        long template = ((Number) ((java.util.List<?>) JsonPath.read(list, "$[?(@.name=='Cihaz kurulumu')].id")).getFirst()).longValue();
        // 5 Ocak 2026 pazartesi
        String made = ok(send("admin", post("/api/projects"), "{\"key\":\"S" + n + "\",\"name\":\"Kurulum\",\"memberIds\":[],\"startOn\":\"2026-01-05\",\"templateId\":" + template + ",\"assign\":{\"Saha teknisyeni\":" + tekin + "}}"));
        assertThat((Integer) JsonPath.read(made, "$.tasks")).isEqualTo(5);
        long id = ((Number) JsonPath.read(made, "$.id")).longValue();
        String tasks = ok(send("tekin", get("/api/tasks?projectId=" + id), null));
        assertThat((java.util.List<?>) JsonPath.read(tasks, "$[?(@.title=='Teslimat ve kurulum' && @.startOn=='2026-01-08' && @.blocked==true && @.assigneeId==" + tekin + ")]")).hasSize(1);
        assertThat((java.util.List<?>) JsonPath.read(ok(send("admin", get("/api/projects/" + id), null)), "$.statuses[?(@.name=='Müşteri onayında')]")).hasSize(1);
        // Bitmiş projeden şablon çıkarılır, ikinci proje aynı işlerle açılır
        long copy = id(send("admin", post("/api/templates/from-project/" + id), "{\"name\":\"Kopya " + n + "\"}"), "$.id");
        assertThat((java.util.List<?>) JsonPath.read(ok(send("admin", get("/api/templates/" + copy), null)), "$.data.tasks[?(@.startDay==3 && @.days==1 && @.role)]")).hasSize(1);
        assertThat((Integer) JsonPath.read(ok(send("admin", post("/api/projects"), "{\"key\":\"K" + n + "\",\"name\":\"İkinci\",\"memberIds\":[],\"templateId\":" + copy + "}")), "$.tasks")).isEqualTo(5);
        fails(403, send("tekin", get("/api/templates"), null));
        // Projede izin verilmeyen iş türü kullanılamaz
        long bug = definition("Hata"), task = definition("Görev");
        long only = id(send("admin", post("/api/projects"), "{\"key\":\"T" + n + "\",\"name\":\"Türlü\",\"memberIds\":[],\"typeIds\":[" + task + "]}"), "$.id");
        String body = "{\"projectId\":" + only + ",\"title\":\"x\",\"priority\":\"NORMAL\",\"progress\":0,\"labels\":[],\"typeId\":";
        fails(422, send("admin", post("/api/tasks"), body + bug + "}"));
        long id2 = id(send("admin", post("/api/tasks"), body + task + "}"), "$.id");

        // Özel alan: tanımla, doldur, denetle
        String field = "{\"entity\":\"TASK\",\"name\":\"Parti no " + n + "\",\"kind\":\"CHOICE\",\"choices\":[\"A\",\"B\"],\"typeIds\":[" + task + "],\"required\":true,\"sort\":1,\"active\":true}";
        fails(403, send("tekin", post("/api/definitions/fields"), field));
        ok(send("admin", post("/api/definitions/fields"), field));
        String extra = "/api/extra/TASK/" + id2;
        long f = ((Number) ((java.util.List<?>) JsonPath.read(ok(send("admin", get(extra), null)), "$[?(@.field.name=='Parti no " + n + "')].field.id")).getFirst()).longValue();
        fails(422, send("admin", put(extra), "[{\"fieldId\":" + f + ",\"value\":\"C\"}]"));
        fails(422, send("admin", put(extra), "[{\"fieldId\":" + f + ",\"value\":\"\"}]"));
        ok(send("admin", put(extra), "[{\"fieldId\":" + f + ",\"value\":\"B\"}]"));
        fails(403, send("tekin", get(extra), null)); // projenin üyesi değil
        assertThat((java.util.List<?>) JsonPath.read(ok(send("admin", get(extra), null)), "$[*].value")).asList().contains("B");
    }

    @Test
    void kasaBankaVeNakitAkisi() throws Exception {
        long cash = ((Number) ((java.util.List<?>) JsonPath.read(ok(send("admin", get("/api/finance/accounts"), null)), "$[?(@.name=='Kasa')].id")).getFirst()).longValue();
        BigDecimal before = cashBalance(cash);
        long customer = customer("null");
        ok(send("admin", post("/api/customers/" + customer + "/payments"), "{\"amount\":300,\"methodId\":" + definition("Nakit") + ",\"date\":\"" + LocalDate.now() + "\"}"));
        assertThat(cashBalance(cash).subtract(before)).isEqualByComparingTo("300");
        ok(send("admin", post("/api/finance/accounts"), "{\"name\":\"Hesap " + n + "\",\"kind\":\"BANK\",\"active\":true,\"methodIds\":[],\"opening\":1000}"));
        long bank = ((Number) ((java.util.List<?>) JsonPath.read(ok(send("admin", get("/api/finance/accounts"), null)), "$[?(@.name=='Hesap " + n + "')].id")).getFirst()).longValue();
        ok(send("admin", post("/api/finance/transfer"), "{\"fromId\":" + bank + ",\"toId\":" + cash + ",\"amount\":250,\"date\":\"" + LocalDate.now() + "\"}"));
        assertThat(cashBalance(bank)).isEqualByComparingTo("750");
        ok(send("admin", post("/api/finance/entries"), "{\"accountId\":" + bank + ",\"amount\":50,\"out\":true,\"title\":\"Masraf\",\"date\":\"" + LocalDate.now() + "\"}"));
        long entry = id(send("admin", get("/api/finance/entries?accountId=" + bank + "&from=" + LocalDate.now() + "&to=" + LocalDate.now()), null), "$[0].id");
        ok(send("admin", post("/api/finance/entries/" + entry + "/reverse"), "{}"));
        fails(422, send("admin", post("/api/finance/entries/" + entry + "/reverse"), "{}"));
        assertThat(cashBalance(bank)).isEqualByComparingTo("750");
        fails(422, send("admin", put("/api/finance/accounts/" + bank), "{\"name\":\"Hesap " + n + "\",\"kind\":\"BANK\",\"active\":false,\"methodIds\":[]}"));
        assertThat((Integer) JsonPath.read(ok(send("admin", get("/api/finance/cashflow"), null)), "$.weeks.length()")).isEqualTo(13);
        fails(403, send("tekin", get("/api/finance/accounts"), null));
    }

    private BigDecimal cashBalance(long account) throws Exception {
        java.util.List<?> l = JsonPath.read(ok(send("admin", get("/api/finance/accounts"), null)), "$[?(@.id==" + account + ")].balance");
        return new BigDecimal(l.getFirst().toString());
    }

    @Test
    void mesaiIzneCevrilirVeOrganizasyon() throws Exception {
        ok(send("admin", post("/api/departments"), "{\"name\":\"Teknik " + n + "\"}"));
        long dep = ((Number) ((java.util.List<?>) JsonPath.read(ok(send("admin", get("/api/departments"), null)), "$[?(@.name=='Teknik " + n + "')].id")).getFirst()).longValue();
        long p = id(send("admin", post("/api/people"), "{\"name\":\"Mesaici " + n + "\",\"annualLeaveDays\":14,\"skills\":[],\"active\":true,\"departmentId\":" + dep + "}"), "$.id");
        ok(send("admin", put("/api/departments/" + dep), "{\"name\":\"Teknik " + n + "\",\"managerId\":" + p + "}"));
        fails(422, send("admin", put("/api/departments/" + dep), "{\"name\":\"Teknik " + n + "\",\"parentId\":" + dep + "}"));
        fails(422, send("admin", delete("/api/departments/" + dep), null));
        for (int d = 2; d <= 6; d++)
            ok(send("admin", post("/api/staff/entries"), "{\"personId\":" + p + ",\"day\":\"2026-03-0" + d + "\",\"start\":\"08:00\",\"end\":\"19:00\",\"breakMinutes\":60}"));
        String comp = "{\"personId\":" + p + ",\"typeId\":" + definition("Mesai karşılığı izin") + ",\"fromDay\":\"2026-04-0%d\",\"toDay\":\"2026-04-0%d\",\"halfDay\":false}";
        fails(422, send("admin", post("/api/staff/leaves"), comp.formatted(1, 1))); // henüz kazanılmadı
        ok(send("admin", post("/api/staff/month/2026-03/settle"), "{\"personId\":" + p + ",\"mode\":\"LEAVE\"}"));
        String sheet = "/api/staff/month/2026-03?personId=" + p;
        assertThat(num(get(sheet), "$.people[0].compLeft")).as("5 x 1,5 + 5 x 1,25").isEqualByComparingTo("13.75");
        fails(422, send("admin", post("/api/staff/entries"), "{\"personId\":" + p + ",\"day\":\"2026-03-10\",\"start\":\"08:00\",\"end\":\"19:00\",\"breakMinutes\":60}")); // ay kapalı
        ok(send("admin", post("/api/staff/leaves"), comp.formatted(1, 1)));
        assertThat(num(get(sheet), "$.people[0].compLeft")).isEqualByComparingTo("5.75");
        fails(422, send("admin", post("/api/staff/leaves"), comp.formatted(2, 2)));
        fails(422, send("admin", delete("/api/staff/month/2026-03/settle/" + p), null)); // kazanılan izin kullanıldı
        ok(send("admin", post("/api/hr/documents"), "{\"personId\":" + p + ",\"typeId\":" + definition("Sürücü belgesi") + ",\"validUntil\":\"" + LocalDate.now().plusDays(3) + "\"}"));
        assertThat((Boolean) JsonPath.read(ok(send("admin", get("/api/hr/documents?personId=" + p), null)), "$[0].expiring")).isTrue();
        fails(403, send("tekin", get("/api/hr/documents"), null));
    }

    // ---- yardımcılar

    @Test
    void bilgiDefteriBenzerCozumuOnerir() throws Exception {
        long customer = customer("null");
        long device = device(customer, "null");
        long first = ticket(customer, device);
        ok(send("tekin", put("/api/tickets/" + first + "/fault"), "{\"groupId\":" + definition("Kağıt sıkışması") + "}"));
        complete(first);
        // Çözüm servis kaydından yazılır ve o kayda bağlanır; teknisyen de yazabilir
        long article = id(send("tekin", post("/api/kb"), "{\"title\":\"Arka kapaktan kağıt sıkıştırıyor\",\"body\":\"Drum aşınmış, değişti.\",\"faultGroupId\":" + definition("Kağıt sıkışması")
                + ",\"deviceModel\":\"Canon iR 2630\",\"tags\":\"drum\",\"ticketId\":" + first + "}"), "$.id");
        // Aynı cihaza açılan yeni kayıtta hem yazı hem eski kaydın çözümü önerilir
        long second = ticket(customer, device);
        String suggest = ok(send("tekin", get("/api/kb/suggest/" + second), null));
        assertThat(JsonPath.<java.util.List<Number>>read(suggest, "$.articles[*].id")).extracting(Number::longValue).contains(article);
        assertThat(JsonPath.<java.util.List<String>>read(suggest, "$.tickets[*].resolution")).contains("Drum değişti");
        assertThat(JsonPath.<java.util.List<Object>>read(suggest, "$.linked")).isEmpty();
        ok(send("tekin", post("/api/kb/" + article + "/tickets/" + second), null));
        assertThat(JsonPath.<java.util.List<Object>>read(ok(send("admin", get("/api/kb/" + article), null)), "$.tickets")).hasSize(2);
        assertThat(JsonPath.<java.util.List<Number>>read(ok(send("admin", get("/api/kb"), null)), "$[?(@.id==" + article + ")].uses")).extracting(Number::intValue).containsExactly(2);
        // Başka teknisyenin kaydına çözüm bağlanamaz
        fails(403, send("tuna", post("/api/kb/" + article + "/tickets/" + second), null));
        // Silmeyi yalnızca ofis yapar; servis kaydının geçmişi ortak geçmiş ucundan okunur
        fails(403, send("tekin", org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/kb/" + article), null));
        assertThat(JsonPath.<java.util.List<String>>read(ok(send("tekin", get("/api/activity/TICKET/" + second), null)), "$[*].message")).anyMatch(m -> m.startsWith("Bilgi defterinden çözüm bağlandı"));
        assertThat(JsonPath.<java.util.List<Object>>read(ok(send("tekin", get("/api/activity/TICKET/" + second + "/sent"), null)), "$")).isEmpty();
    }

    @Test
    void servisDurumlariVeGecisleriTanimlanir() throws Exception {
        long customer = customer("null");
        long ticket = ticket(customer, device(customer, "null"));
        String flow = ok(send("tekin", get("/api/tickets/states"), null));
        java.util.function.Function<String, Long> state = name -> JsonPath.<java.util.List<Number>>read(flow, "$.states[?(@.name=='" + name + "')].id").get(0).longValue();
        assertThat(JsonPath.<Number>read(ok(send("tekin", get("/api/tickets/" + ticket), null)), "$.ticket.stateId").longValue()).isEqualTo(state.apply("Açık"));
        // Tanımlı geçiş yapılır, sınıf (status) durumla birlikte değişir ve akışa yazılır
        ok(send("tekin", put("/api/tickets/" + ticket + "/state"), "{\"stateId\":" + state.apply("Müşteri onayı bekliyor") + "}"));
        String now = ok(send("tekin", get("/api/tickets/" + ticket), null));
        assertThat(JsonPath.<String>read(now, "$.ticket.status")).isEqualTo("WAITING_PART");
        assertThat(JsonPath.<java.util.List<String>>read(ok(send("tekin", get("/api/activity/TICKET/" + ticket), null)), "$[?(@.flow==true)].message")).first().isEqualTo("Müşteri onayı bekliyor");
        // Tanımlı olmayan geçiş reddedilir (beklemeden açığa dönülmez); tamamlamak için yapılan iş yazılır
        fails(422, send("tekin", put("/api/tickets/" + ticket + "/state"), "{\"stateId\":" + state.apply("Açık") + "}"));
        fails(422, send("tekin", put("/api/tickets/" + ticket + "/state"), "{\"stateId\":" + state.apply("Tamamlandı") + "}"));
        ok(send("tekin", put("/api/tickets/" + ticket + "/state"), "{\"stateId\":" + state.apply("Tamamlandı") + ",\"resolution\":\"Bitti\"}"));
        // Yönetici yeni durum ekler; teknisyen ekleyemez
        fails(403, send("tekin", post("/api/tickets/states"), "{\"name\":\"Yerinde işlemde\",\"category\":\"IN_PROGRESS\",\"sort\":25,\"active\":true}"));
        long added = id(send("admin", post("/api/tickets/states"), "{\"name\":\"Sınama durumu\",\"category\":\"IN_PROGRESS\",\"sort\":25,\"active\":true}"), "$.id");
        ok(send("admin", org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/tickets/states/" + added), null));
    }

    @Test
    void birZiyarettenBirdenFazlaCihaz() throws Exception {
        long customer = customer("null");
        long first = ticket(customer, device(customer, "null"));
        long other = id(send("admin", post("/api/devices"), "{\"customerId\":%d,\"brand\":\"Canon\",\"model\":\"iR 2630\",\"serialNo\":\"SN-IKINCI-%d\",\"color\":false,\"warrantyUntil\":null,\"active\":true}".formatted(customer, customer)), "$.id");
        long tech = users.findByUsername("tekin").orElseThrow().getId();
        long second = id(send("admin", post("/api/tickets"), "{\"customerId\":%d,\"deviceId\":%d,\"typeId\":%d,\"priority\":\"NORMAL\",\"complaint\":\"Bakım\",\"technicianId\":%d,\"withTicketId\":%d}"
                .formatted(customer, other, definition("Arıza"), tech, first)), "$.id");
        // Her cihazın kendi kaydı vardır, ikisi birbirini gösterir
        assertThat(JsonPath.<java.util.List<Number>>read(ok(send("tekin", get("/api/tickets/" + first + "/siblings"), null)), "$[*].id")).extracting(Number::longValue).containsExactly(second);
        assertThat(JsonPath.<java.util.List<Number>>read(ok(send("tekin", get("/api/tickets/" + second + "/siblings"), null)), "$[*].id")).extracting(Number::longValue).containsExactly(first);
        // Başka müşterinin kaydına bağlanamaz
        long stranger = customer("null");
        fails(422, send("admin", post("/api/tickets"), "{\"customerId\":%d,\"typeId\":%d,\"priority\":\"NORMAL\",\"complaint\":\"x\",\"withTicketId\":%d}".formatted(stranger, definition("Arıza"), first)));
    }

    /** Her cihazın kaydı ayrıdır ama müşteri tek fatura ister: ziyaretin tamamlanmış kayıtları tek satışta ve tek faturada toplanır. */
    @Test
    void ziyaretinKayitlariTekFaturadaToplanir() throws Exception {
        long customer = customer("null");
        long first = ticket(customer, device(customer, "null"));
        long other = id(send("admin", post("/api/devices"), "{\"customerId\":%d,\"brand\":\"Canon\",\"model\":\"iR 2630\",\"serialNo\":\"SN-ZYR-%d\",\"color\":false,\"warrantyUntil\":null,\"active\":true}".formatted(customer, customer)), "$.id");
        long tech = users.findByUsername("tekin").orElseThrow().getId();
        long second = id(send("admin", post("/api/tickets"), "{\"customerId\":%d,\"deviceId\":%d,\"typeId\":%d,\"priority\":\"NORMAL\",\"complaint\":\"Bakım\",\"technicianId\":%d,\"withTicketId\":%d}"
                .formatted(customer, other, definition("Arıza"), tech, first)), "$.id");
        ok(send("admin", put("/api/tickets/" + first + "/billing"), "{\"laborCovered\":false,\"partsCovered\":false,\"laborRate\":750,\"laborFee\":1200}"));
        ok(send("admin", put("/api/tickets/" + second + "/billing"), "{\"laborCovered\":false,\"partsCovered\":false,\"laborRate\":750,\"laborFee\":800}"));
        complete(first);
        fails(422, send("admin", post("/api/tickets/" + first + "/invoice-visit"), null)); // diğeri henüz tamamlanmadı
        complete(second);
        long invoice = id(send("admin", post("/api/tickets/" + second + "/invoice-visit"), null), "$.invoiceId");
        String inv = ok(send("admin", get("/api/invoices/" + invoice), null));
        assertThat(JsonPath.<Number>read(inv, "$.net").doubleValue()).isEqualTo(2000);
        assertThat(JsonPath.<java.util.List<Object>>read(inv, "$.lines[*]")).hasSize(2);
        // İkisi de faturalandı, tek satış var; ayrıca faturalanamazlar
        assertThat(jdbc.sql("select count(*) from ticket where invoice_id = :i").param("i", invoice).query(Long.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("select count(*) from sale_order where source_kind = 'SERVICE' and source_id in (:a, :b) and status <> 'CANCELLED'").param("a", first).param("b", second).query(Long.class).single()).isEqualTo(1);
        fails(422, send("admin", post("/api/tickets/" + first + "/invoice"), null));
        // Fatura iptal edilince ikisi de yeniden faturalanabilir
        ok(send("admin", post("/api/invoices/" + invoice + "/cancel"), null));
        assertThat(jdbc.sql("select count(*) from ticket where invoice_id is not null and id in (:a, :b)").param("a", first).param("b", second).query(Long.class).single()).isZero();
        long alone = id(send("admin", post("/api/tickets/" + first + "/invoice"), null), "$.invoiceId");
        assertThat(JsonPath.<Number>read(ok(send("admin", get("/api/invoices/" + alone), null)), "$.net").doubleValue()).isEqualTo(1200);
    }

    @Test
    void iscilikToplamUcretleDeYazilir() throws Exception {
        long customer = customer("null");
        long ticket = ticket(customer, device(customer, "null"));
        ok(send("tekin", post("/api/tickets/" + ticket + "/work"), "{\"minutes\":90,\"date\":\"" + java.time.LocalDate.now() + "\"}"));
        // Toplam işçilik yazılınca süre x saat ücreti yerine o yansır ve tek kalem faturalanır
        ok(send("admin", put("/api/tickets/" + ticket + "/billing"), "{\"laborCovered\":false,\"partsCovered\":false,\"laborRate\":750,\"laborFee\":1200}"));
        assertThat(JsonPath.<Number>read(ok(send("admin", get("/api/tickets/" + ticket), null)), "$.billableNet").doubleValue()).isEqualTo(1200);
        complete(ticket);
        long invoice = id(send("admin", post("/api/tickets/" + ticket + "/invoice"), null), "$.invoiceId");
        assertThat(JsonPath.<Number>read(ok(send("admin", get("/api/invoices/" + invoice), null)), "$.net").doubleValue()).isEqualTo(1200);
    }

    @Test
    void stoktakiCihazKirayaVerilirVeGeriDoner() throws Exception {
        long customer = customer("null");
        long product = product("40000");
        ok(send("admin", post("/api/products/" + product + "/receive"), "{\"qty\":2,\"unitCost\":25000}"));
        // Kiraya verilince stoktan bir adet düşer, cihaz "bizim, kirada" olur
        String device = ok(send("admin", post("/api/devices"), "{\"customerId\":%d,\"brand\":\"Canon\",\"model\":\"iR 2630\",\"serialNo\":\"SN-KIRA-%d\",\"color\":false,\"active\":true,\"rentProductId\":%d}".formatted(customer, customer, product)));
        assertThat(JsonPath.<String>read(device, "$.ownership")).isEqualTo("RENTED");
        assertThat(JsonPath.<Number>read(ok(send("admin", get("/api/products/" + product), null)), "$.stockQty").doubleValue()).isEqualTo(1);
        long id = JsonPath.<Number>read(device, "$.id").longValue();
        // Geri dönünce stoğa girer, cihaz kartı pasife alınır; ikinci kez döndürülemez
        ok(send("admin", post("/api/devices/" + id + "/return-rental"), null));
        assertThat(JsonPath.<Number>read(ok(send("admin", get("/api/products/" + product), null)), "$.stockQty").doubleValue()).isEqualTo(2);
        assertThat(JsonPath.<Boolean>read(ok(send("admin", get("/api/devices/" + id), null)), "$.active")).isFalse();
        fails(422, send("admin", post("/api/devices/" + id + "/return-rental"), null));
    }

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
