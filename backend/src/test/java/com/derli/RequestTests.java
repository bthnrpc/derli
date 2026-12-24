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
 * Talep ve onay, bütçe, demirbaş ve alışta "nereye gidiyor" ayrımı (21 Aralık 2026): çalışan ister, amiri ve bütçe sahibi sırayla onaylar,
 * onaylanan talep bütçede ayrılır, alış yapılınca harcanana geçer; alınan şey stoğa, birimin kullanımına, demirbaşa ya da bir işe gider.
 */
@SpringBootTest(properties = {"derli.admin-password=test-sifre-1"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class RequestTests {
    private static final AtomicInteger SEQ = new AtomicInteger(900);
    @Autowired MockMvc mvc;
    @Autowired AppUserRepository users;
    @Autowired JdbcClient jdbc;
    private int n;
    private String calisan, amir, sahip;
    private long department, calisanPerson, amirPerson, sahipPerson;

    @BeforeEach
    void setUp() {
        n = SEQ.incrementAndGet();
        calisan = "calisan" + n;
        amir = "amir" + n;
        sahip = "sahip" + n;
        // Birim: yöneticisi amir, üyesi çalışan. Bütçe sahibi ayrı bir kişidir.
        amirPerson = person(amir, "Amir " + n, "Ofis çalışanı");
        sahipPerson = person(sahip, "Bütçe Sahibi " + n, "Ofis çalışanı");
        calisanPerson = person(calisan, "Çalışan " + n, "Proje çalışanı");
        department = jdbc.sql("insert into department (name, manager_id) values (:n, :m) returning id").param("n", "Pazarlama " + n).param("m", amirPerson).query(Long.class).single();
        jdbc.sql("update person set department_id = :d where id in (:a, :c)").param("d", department).param("a", amirPerson).param("c", calisanPerson).update();
    }

    private long person(String username, String name, String role) {
        AppUser u = new AppUser();
        u.setUsername(username);
        u.setFullName(name);
        u.setPasswordHash("x");
        u.setRole(AppUser.Role.USER);
        u.setAccessRoleId(TestRoles.id(jdbc, role));
        Long user = users.save(u).getId();
        return jdbc.sql("insert into person (name, annual_leave_days, skills, active, user_id) values (:n, 14, '[]', true, :u) returning id").param("n", name).param("u", user).query(Long.class).single();
    }

    @Test
    void talepOnaylanirButcedenDuserAlisYapilir() throws Exception {
        long budget = num(ok("admin", post("/api/budgets"), "{\"name\":\"Fuar " + n + "\",\"fromDay\":\"2026-01-01\",\"toDay\":\"2027-12-31\",\"amount\":10000,\"ownerId\":" + sahipPerson + ",\"active\":true}"), "$.budget.id");
        long type = definition("Satınalma talebi");

        // Çalışan fuar için stant ister: birimin kullanımına, fuar bütçesinden
        String options = ok(calisan, get("/api/requests/options"), null);
        assertThat(JsonPath.<List<String>>read(options, "$.budgets[*].name")).contains("Fuar " + n);
        assertThat(num(options, "$.myDepartmentId")).isEqualTo(department);
        String body = "{\"typeId\":" + type + ",\"title\":\"Fuar standı\",\"description\":\"3x3 stant\",\"amount\":4000,\"useKind\":\"CONSUME\",\"departmentId\":" + department + ",\"budgetId\":" + budget + "}";
        assertThat(send(calisan, post("/api/requests"), body.replace("\"amount\":4000,", "")).getStatus()).as("satınalma talebinde tutar şart").isEqualTo(422);
        String created = ok(calisan, post("/api/requests"), body);
        long request = num(created, "$.request.id");
        assertThat(JsonPath.<String>read(created, "$.request.no")).startsWith("TLP-");
        assertThat(JsonPath.<List<String>>read(created, "$.steps[*].who")).containsExactly("MANAGER", "BUDGET_OWNER");
        assertThat(JsonPath.<List<String>>read(created, "$.steps[*].approver")).containsExactly("Amir " + n, "Bütçe Sahibi " + n);
        assertThat(JsonPath.<List<String>>read(created, "$.steps[*].status")).containsExactly("PENDING", "WAITING");
        assertThat(JsonPath.<String>read(created, "$.request.waitingFor")).isEqualTo("Amir " + n);

        // Görünürlük: çalışan kendi talebini, amir onayına geleni görür; ilgisiz çalışan göremez, sırası gelmeyen onaylayamaz
        String other = "yabanci" + n;
        person(other, "Yabancı " + n, "Proje çalışanı");
        assertThat(send(other, get("/api/requests/" + request), null).getStatus()).isEqualTo(404);
        assertThat(ids(ok(other, get("/api/requests?scope=all"), null))).doesNotContain(request);
        assertThat(ids(ok(amir, get("/api/requests?scope=decide"), null))).contains(request);
        assertThat(ids(ok(sahip, get("/api/requests?scope=decide"), null))).as("sıra bütçe sahibine gelmedi").doesNotContain(request);
        assertThat(send(sahip, post("/api/requests/" + request + "/approve"), "{}").getStatus()).isEqualTo(403);
        assertThat(send(calisan, post("/api/requests/" + request + "/approve"), "{}").getStatus()).as("kendi talebini onaylayamaz").isEqualTo(403);
        assertThat(notified(amir)).anyMatch(m -> m.contains("Onayınızı bekleyen talep"));

        // Onay bekleyen talep bütçede "istenen" olarak görünür, ayrılmış sayılmaz
        assertThat(budget(budget, "asked")).isEqualTo(4000);
        assertThat(budget(budget, "remaining")).isEqualTo(10000);
        ok(amir, post("/api/requests/" + request + "/approve"), "{\"note\":\"Uygun\"}");
        String approved = ok(sahip, post("/api/requests/" + request + "/approve"), "{}");
        assertThat(JsonPath.<String>read(approved, "$.request.status")).isEqualTo("APPROVED");
        assertThat(notified(calisan)).anyMatch(m -> m.contains("Talebiniz onaylandı"));
        assertThat(budget(budget, "reserved")).isEqualTo(4000);
        assertThat(budget(budget, "remaining")).isEqualTo(6000);
        assertThat(ids(ok("admin", get("/api/requests?scope=purchase"), null))).contains(request);

        // Alış talepten açılır: talep kapanır, tutar "bekleyen"den "harcanan"a geçer (KDV hariç gerçek tutarla)
        long supplier = num(ok("admin", post("/api/suppliers"), "{\"title\":\"Stantçı " + n + "\",\"paymentDays\":30,\"active\":true}"), "$.id");
        long expense = definition("Diğer gider");
        String purchase = ok("admin", post("/api/purchases"), "{\"supplierId\":" + supplier + ",\"no\":\"ST-" + n + "\",\"docDate\":\"" + LocalDate.now() + "\",\"requestId\":" + request + ",\"lines\":["
                + "{\"expenseTypeId\":" + expense + ",\"description\":\"Fuar standı\",\"qty\":1,\"unitPrice\":3500,\"vatRate\":20,\"useKind\":\"CONSUME\",\"departmentId\":" + department + ",\"budgetId\":" + budget + "}]}");
        long purchaseId = num(purchase, "$.purchase.id");
        assertThat(num(purchase, "$.requestId")).isEqualTo(request);
        assertThat(JsonPath.<String>read(ok(calisan, get("/api/requests/" + request), null), "$.request.status")).isEqualTo("DONE");
        assertThat(budget(budget, "spent")).isEqualTo(3500);
        assertThat(budget(budget, "reserved")).isZero();
        assertThat(budget(budget, "remaining")).isEqualTo(6500);
        assertThat(JsonPath.<List<String>>read(ok("admin", get("/api/budgets/" + budget), null), "$.spends[*].purchaseNo")).containsExactly("ST-" + n);
        assertThat(send("admin", post("/api/requests/" + request + "/cancel"), null).getStatus()).as("alınmış talep iptal edilmez").isEqualTo(422);
        // Alış iptal edilince talep yeniden "alınacak" olur ve tutar yeniden ayrılır
        ok("admin", post("/api/purchases/" + purchaseId + "/cancel"), null);
        assertThat(JsonPath.<String>read(ok(calisan, get("/api/requests/" + request), null), "$.request.status")).isEqualTo("APPROVED");
        assertThat(budget(budget, "spent")).isZero();
        assertThat(budget(budget, "reserved")).isEqualTo(4000);
        assertThat(send("admin", delete("/api/budgets/" + budget), null).getStatus()).as("kullanılmış bütçe silinmez").isEqualTo(422);
    }

    @Test
    void retVeIptal() throws Exception {
        long type = definition("Genel talep");
        // Genel talepte bütçe yoktur: bütçe sahibi adımı hiç oluşmaz
        long request = num(ok(calisan, post("/api/requests"), "{\"typeId\":" + type + ",\"title\":\"Evden çalışma\"}"), "$.request.id");
        assertThat(JsonPath.<List<String>>read(ok(calisan, get("/api/requests/" + request), null), "$.steps[*].who")).containsExactly("MANAGER");
        assertThat(send(amir, post("/api/requests/" + request + "/reject"), "{}").getStatus()).as("ret nedeni şart").isEqualTo(422);
        assertThat(JsonPath.<String>read(ok(amir, post("/api/requests/" + request + "/reject"), "{\"note\":\"Bu hafta olmaz\"}"), "$.request.status")).isEqualTo("REJECTED");
        assertThat(notified(calisan)).anyMatch(m -> m.contains("reddedildi"));
        assertThat(send(amir, post("/api/requests/" + request + "/approve"), "{}").getStatus()).as("karara bağlanmış talep").isEqualTo(422);
        assertThat(ok("admin", get("/api/activity/REQUEST/" + request), null)).contains("reddetti: Bu hafta olmaz");

        // Amirin kendi talebi kendisine düşmez: üst birim olmadığı için yöneticiye gider
        long own = num(ok(amir, post("/api/requests"), "{\"typeId\":" + type + ",\"title\":\"Eğitim\"}"), "$.request.id");
        String detail = ok(amir, get("/api/requests/" + own), null);
        assertThat(JsonPath.<List<String>>read(detail, "$.steps[*].approver")).containsExactly("Yönetici");
        assertThat(JsonPath.<Boolean>read(detail, "$.request.canDecide")).isFalse();
        assertThat(JsonPath.<String>read(ok(amir, post("/api/requests/" + own + "/cancel"), null), "$.request.status")).isEqualTo("CANCELLED");

        // Onay zinciri Ayarlar'dan değişir: 1.000 ₺ üstünde belirli bir kullanıcı da onaylar
        long extra = users.findByUsername(sahip).orElseThrow().getId();
        String rules = "[{\"stepNo\":1,\"who\":\"MANAGER\",\"minAmount\":0},{\"stepNo\":2,\"who\":\"USER\",\"userId\":" + extra + ",\"minAmount\":1000}]";
        assertThat(send(amir, put("/api/requests/rules/" + type), rules).getStatus()).as("zinciri yalnız yönetici değiştirir").isEqualTo(403);
        try {
            ok("admin", put("/api/requests/rules/" + type), rules);
            assertThat(JsonPath.<List<String>>read(ok(calisan, post("/api/requests"), "{\"typeId\":" + type + ",\"title\":\"Küçük\",\"amount\":500}"), "$.steps[*].who")).containsExactly("MANAGER");
            assertThat(JsonPath.<List<String>>read(ok(calisan, post("/api/requests"), "{\"typeId\":" + type + ",\"title\":\"Büyük\",\"amount\":1500}"), "$.steps[*].who")).containsExactly("MANAGER", "USER");
        } finally {
            ok("admin", put("/api/requests/rules/" + type), "[{\"stepNo\":1,\"who\":\"MANAGER\",\"minAmount\":0}]");
        }
    }

    @Test
    void alinanSeyNereyeGider() throws Exception {
        long supplier = num(ok("admin", post("/api/suppliers"), "{\"title\":\"Toptancı " + n + "\",\"paymentDays\":30,\"active\":true}"), "$.id");
        long product = num(ok("admin", post("/api/products"), "{\"sku\":\"NG" + n + "\",\"name\":\"Kağıt " + n + "\",\"typeId\":" + definition("Yedek parça") + ",\"unit\":\"Adet\",\"salePrice\":100,\"vatRate\":20,\"maxStock\":0,\"active\":true}"), "$.id");
        long project = num(ok("admin", post("/api/projects"), "{\"name\":\"Fuar projesi " + n + "\",\"key\":\"FR" + n + "\",\"memberIds\":[]}"), "$.id");
        String head = "{\"supplierId\":" + supplier + ",\"docDate\":\"" + LocalDate.now() + "\",\"no\":\"";
        // Aynı üründen: 10 adet stoğa, 5 adet birimin kullanımına. Yalnızca stoğa alınan stoğu artırır
        String purchase = ok("admin", post("/api/purchases"), head + "NG-" + n + "\",\"lines\":["
                + "{\"productId\":" + product + ",\"qty\":10,\"unitPrice\":50,\"vatRate\":20,\"useKind\":\"STOCK\"},"
                + "{\"productId\":" + product + ",\"qty\":5,\"unitPrice\":50,\"vatRate\":20,\"useKind\":\"CONSUME\",\"departmentId\":" + department + "},"
                + "{\"description\":\"Dizüstü bilgisayar\",\"qty\":2,\"unitPrice\":30000,\"vatRate\":20,\"useKind\":\"ASSET\",\"departmentId\":" + department + "},"
                + "{\"description\":\"Fuar afişi baskısı\",\"qty\":1,\"unitPrice\":800,\"vatRate\":20,\"useKind\":\"JOB\",\"projectId\":" + project + "}]}");
        long purchaseId = num(purchase, "$.purchase.id");
        assertThat(JsonPath.<Number>read(ok("admin", get("/api/products/" + product), null), "$.stockQty").doubleValue()).isEqualTo(10);
        assertThat(JsonPath.<List<String>>read(purchase, "$.lines[*].useKind")).containsExactly("STOCK", "CONSUME", "ASSET", "JOB");
        assertThat(JsonPath.<String>read(purchase, "$.lines[3].projectName")).isEqualTo("Fuar projesi " + n);

        // Demirbaş satırı adet kadar demirbaş açar; biri çalışana zimmetlenir ve özlüğünde görünür
        List<Integer> assets = JsonPath.read(purchase, "$.assets[*].id");
        assertThat(assets).hasSize(2);
        long asset = assets.get(0);
        String day = LocalDate.now().toString();
        assertThat(JsonPath.<Number>read(ok("admin", get("/api/assets/" + asset), null), "$.asset.cost").doubleValue()).isEqualTo(30000);
        ok("admin", post("/api/assets/" + asset + "/assign"), "{\"personId\":" + calisanPerson + ",\"day\":\"" + day + "\"}");
        assertThat(JsonPath.<List<String>>read(ok("admin", get("/api/hr/assets?personId=" + calisanPerson), null), "$[*].name")).containsExactly("Dizüstü bilgisayar");
        assertThat(send("admin", post("/api/assets/" + asset + "/dispose"), "{\"day\":\"" + day + "\"}").getStatus()).as("zimmetli demirbaş").isEqualTo(422);
        assertThat(send("admin", post("/api/purchases/" + purchaseId + "/cancel"), null).getStatus()).as("zimmetli demirbaşın alışı").isEqualTo(422);
        // Başkasına verilince ilk zimmet kapanır
        ok("admin", post("/api/assets/" + asset + "/assign"), "{\"personId\":" + amirPerson + ",\"day\":\"" + day + "\"}");
        String held = ok("admin", get("/api/assets/" + asset), null);
        assertThat(JsonPath.<List<Object>>read(held, "$.history[*]")).hasSize(2);
        assertThat(JsonPath.<String>read(held, "$.asset.personName")).isEqualTo("Amir " + n);
        ok("admin", post("/api/assets/" + asset + "/return"), "{\"day\":\"" + day + "\"}");
        assertThat(ok("admin", get("/api/activity/ASSET/" + asset), null)).contains("Zimmetlendi", "Geri alındı");

        // Kurallar: stoğa girecek satır ürün ister, iş için alınan tek bir işe bağlanır, ürünsüz satır yalnız demirbaş ve iş içindir
        String line = "\",\"lines\":[%s]}";
        assertThat(send("admin", post("/api/purchases"), head + "X1-" + n + line.formatted("{\"description\":\"Bir şey\",\"qty\":1,\"unitPrice\":1,\"vatRate\":20,\"useKind\":\"STOCK\"}")).getStatus()).isEqualTo(422);
        assertThat(send("admin", post("/api/purchases"), head + "X2-" + n + line.formatted("{\"description\":\"Bir şey\",\"qty\":1,\"unitPrice\":1,\"vatRate\":20,\"useKind\":\"JOB\"}")).getStatus()).isEqualTo(422);
        // Listede olmayan şey birimin kullanımına da alınabilir ("fuar standı" gibi); yalnız stoğa giremez
        ok("admin", post("/api/purchases"), head + "X3-" + n + line.formatted("{\"description\":\"Bir şey\",\"qty\":1,\"unitPrice\":1,\"vatRate\":20,\"useKind\":\"CONSUME\"}"));
        assertThat(send("admin", post("/api/purchases"), head + "X5-" + n + line.formatted("{\"qty\":1,\"unitPrice\":1,\"vatRate\":20,\"useKind\":\"CONSUME\"}")).getStatus()).as("ne alındığı yazılmalı").isEqualTo(422);

        // Hizmet (stoğu tutulmayan kalem): satılır ve alınır ama stok hareketi yazılmaz
        String service = "{\"sku\":\"HZ" + n + "\",\"name\":\"Kurulum işçiliği " + n + "\",\"typeId\":" + definition("Yedek parça") + ",\"unit\":\"Adet\",\"salePrice\":500,\"vatRate\":20,\"maxStock\":0,\"active\":true,\"tracked\":false}";
        long hizmet = num(ok("admin", post("/api/products"), service), "$.id");
        ok("admin", post("/api/purchases"), head + "X6-" + n + line.formatted("{\"productId\":" + hizmet + ",\"qty\":3,\"unitPrice\":100,\"vatRate\":20}"));
        String after = ok("admin", get("/api/products/" + hizmet), null);
        assertThat(JsonPath.<Number>read(after, "$.stockQty").doubleValue()).isZero();
        assertThat(JsonPath.<Boolean>read(after, "$.tracked")).isFalse();
        assertThat(send("admin", post("/api/products/" + hizmet + "/count"), "{\"counted\":5,\"note\":\"Sayım\"}").getStatus()).as("hizmet sayılmaz").isEqualTo(422);
        assertThat(send("admin", put("/api/products/" + product), service.replace("HZ" + n, "NG" + n)).getStatus()).as("stoğu olan ürünün takibi kapatılmaz").isEqualTo(422);
        // Eski biçim (nereye gittiği yazılmamış) aynen çalışır: ürün stoğa, gider türü gidere
        ok("admin", post("/api/purchases"), head + "X4-" + n + line.formatted("{\"productId\":" + product + ",\"qty\":1,\"unitPrice\":50,\"vatRate\":20}"));
        assertThat(JsonPath.<Number>read(ok("admin", get("/api/products/" + product), null), "$.stockQty").doubleValue()).isEqualTo(11);

        // İptal: yalnız stoğa giren geri çıkar, zimmetsiz demirbaşlar kullanım dışı olur
        ok("admin", post("/api/purchases/" + purchaseId + "/cancel"), null);
        assertThat(JsonPath.<Number>read(ok("admin", get("/api/products/" + product), null), "$.stockQty").doubleValue()).isEqualTo(1);
        assertThat(JsonPath.<String>read(ok("admin", get("/api/assets/" + asset), null), "$.asset.status")).isEqualTo("DISPOSED");
    }

    @Test
    void izinTalebiOnayZincirindenGecer() throws Exception {
        long annual = definition("Yıllık izin");
        // Çalışan izni Mesaim ekranından ister: izin "bekliyor" olarak yazılır ve amirine giden bir talep doğar
        ok(calisan, post("/api/staff/leaves"), "{\"typeId\":" + annual + ",\"fromDay\":\"2027-03-15\",\"toDay\":\"2027-03-17\",\"halfDay\":false,\"note\":\"Aile ziyareti\"}");
        long leave = num(ok(calisan, get("/api/staff/leaves?personId=" + calisanPerson), null), "$[0].id");
        String mine = ok(calisan, get("/api/requests?scope=mine"), null);
        long request = num(mine, "$[0].id");
        assertThat(JsonPath.<String>read(mine, "$[0].typeName")).isEqualTo("İzin talebi");
        assertThat(JsonPath.<String>read(mine, "$[0].title")).startsWith("Yıllık izin: 15 Mart 2027");
        assertThat(JsonPath.<String>read(mine, "$[0].waitingFor")).isEqualTo("Amir " + n);
        assertThat(JsonPath.<List<String>>read(ok(calisan, get("/api/requests/options"), null), "$.types[*].name")).as("izin talebi talep formundan açılmaz").doesNotContain("İzin talebi");
        // Amir onaylayınca izin kesinleşir
        ok(amir, post("/api/requests/" + request + "/approve"), "{}");
        assertThat(leaveStatus(leave)).isEqualTo("APPROVED");

        // Reddedilen talep izni de reddeder
        ok(calisan, post("/api/staff/leaves"), "{\"typeId\":" + annual + ",\"fromDay\":\"2027-04-05\",\"toDay\":\"2027-04-05\",\"halfDay\":true}");
        long second = jdbc.sql("select max(id) from leave_request where person_id = :p").param("p", calisanPerson).query(Long.class).single();
        long secondRequest = jdbc.sql("select id from request where source_kind = 'LEAVE' and source_id = :l").param("l", second).query(Long.class).single();
        ok(amir, post("/api/requests/" + secondRequest + "/reject"), "{\"note\":\"O gün teslim var\"}");
        assertThat(leaveStatus(second)).isEqualTo("REJECTED");

        // Çalışan talebinden vazgeçerse bekleyen izin silinir
        ok(calisan, post("/api/staff/leaves"), "{\"typeId\":" + annual + ",\"fromDay\":\"2027-05-10\",\"toDay\":\"2027-05-11\",\"halfDay\":false}");
        long third = jdbc.sql("select max(id) from leave_request where person_id = :p").param("p", calisanPerson).query(Long.class).single();
        ok(calisan, post("/api/requests/" + jdbc.sql("select id from request where source_kind = 'LEAVE' and source_id = :l").param("l", third).query(Long.class).single() + "/cancel"), null);
        assertThat(jdbc.sql("select count(*) from leave_request where id = :l").param("l", third).query(Long.class).single()).isZero();

        // Ofis izni kendi ekranından onaylarsa onaydaki talep de kapanır
        ok(calisan, post("/api/staff/leaves"), "{\"typeId\":" + annual + ",\"fromDay\":\"2027-06-07\",\"toDay\":\"2027-06-08\",\"halfDay\":false}");
        long fourth = jdbc.sql("select max(id) from leave_request where person_id = :p").param("p", calisanPerson).query(Long.class).single();
        ok("admin", post("/api/staff/leaves/" + fourth + "/approve"), "{}");
        assertThat(jdbc.sql("select status from request where source_kind = 'LEAVE' and source_id = :l").param("l", fourth).query(String.class).single()).isEqualTo("APPROVED");
        assertThat(ids(ok(amir, get("/api/requests?scope=decide"), null))).as("amirde bekleyen kalmaz").isEmpty();
    }

    private String leaveStatus(long id) {
        return jdbc.sql("select status from leave_request where id = :l").param("l", id).query(String.class).single();
    }

    // ---- yardımcılar

    private double budget(long id, String field) throws Exception {
        return JsonPath.<Number>read(ok("admin", get("/api/budgets/" + id), null), "$.budget." + field).doubleValue();
    }

    private List<Long> ids(String json) {
        return JsonPath.<List<Number>>read(json, "$[*].id").stream().map(Number::longValue).toList();
    }

    private List<String> notified(String username) {
        return jdbc.sql("select message from notification where user_id = (select id from app_user where username = :u)").param("u", username).query(String.class).list();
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
