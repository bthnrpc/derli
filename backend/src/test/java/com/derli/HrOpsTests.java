package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.derli.security.AppUser;
import com.derli.security.AppUserRepository;
import com.jayway.jsonpath.JsonPath;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Çalışma planı, bordro verileri, işe alım, performans; satış noktasında bekleyen satışın bir kez yazılması; üretimde adım, süre ve fire;
 * depo işleri (bekleyen mal kabulü, sevk, hareketsiz stok).
 */
class HrOpsTests extends Api {
    @Autowired AppUserRepository users;

    /** Kendi mesaisini tutan sıradan çalışan: kullanıcı ve çalışan kartı. extra: role eklenecek bölüm (boşsa yok). */
    private long[] worker(String tag, String extra) {
        AppUser u = new AppUser();
        u.setUsername(tag + n);
        u.setFullName("Çalışan " + tag + n);
        u.setPasswordHash("x");
        u.setRole(AppUser.Role.USER);
        long role = TestRoles.id(jdbc, "Proje çalışanı");
        if (extra != null && jdbc.sql("select count(*) from access_role_area where role_id = :r and area = :a").param("r", role).param("a", extra).query(Long.class).single() == 0)
            jdbc.sql("insert into access_role_area (role_id, area, level) values (:r, :a, 'WRITE')").param("r", role).param("a", extra).update();
        u.setAccessRoleId(role);
        long userId = users.save(u).getId();
        long person = jdbc.sql("insert into person (name, annual_leave_days, skills, active, user_id) values (:n, 14, '[]', true, :u) returning id").param("n", "Çalışan " + tag + n).param("u", userId).query(Long.class).single();
        return new long[] {userId, person};
    }

    private MockHttpServletResponse as(String who, MockHttpServletRequestBuilder req, String json) throws Exception {
        req.with(user(who).roles("USER")).with(csrf());
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return mvc.perform(req).andReturn().getResponse();
    }

    private String body(MockHttpServletResponse r) throws Exception {
        String b = r.getContentAsString(StandardCharsets.UTF_8);
        assertThat(r.getStatus()).as(b).isEqualTo(200);
        return b;
    }

    @Test
    void calismaPlaniVeBordroVerileri() throws Exception {
        long[] w = worker("plan", null);
        long other = jdbc.sql("insert into person (name, annual_leave_days, skills, active) values (:n, 14, '[]', true) returning id").param("n", "Öteki " + n).query(Long.class).single();
        String who = "plan" + n;
        String plan = body(as(who, get("/api/staff/places"), null));
        assertThat(JsonPath.<List<String>>read(plan, "$.places[*].name")).contains("Ofis", "Uzaktan", "Sahada");
        assertThat(JsonPath.<List<Object>>read(plan, "$.days")).hasSize(7);
        long office = definition("Ofis"), remote = definition("Uzaktan");

        // Haftalık düzen: hafta içi ofis. Bugün için ayrıca "uzaktan" yazılınca o gün düzeni ezer
        body(as(who, put("/api/staff/places/default"), "{\"personId\":" + w[1] + ",\"week\":[" + office + "," + office + "," + office + "," + office + "," + office + ",null,null]}"));
        String set = body(as(who, put("/api/staff/places"), "{\"personId\":" + w[1] + ",\"days\":[\"" + today + "\"],\"placeId\":" + remote + "}"));
        List<Object> mine = JsonPath.read(set, "$.people[?(@.personId==" + w[1] + ")].days[?(@.day=='" + today + "')]");
        assertThat(JsonPath.<Number>read(mine.get(0), "$.placeId").longValue()).isEqualTo(remote);
        assertThat(JsonPath.<Boolean>read(mine.get(0), "$.own")).isTrue();
        assertThat(as(who, put("/api/staff/places"), "{\"personId\":" + other + ",\"days\":[\"" + today + "\"],\"placeId\":" + remote + "}").getStatus()).as("başkasının planını değiştiremez").isEqualTo(403);
        String now = ok(get("/api/staff/places/today"), null);
        assertThat(JsonPath.<List<String>>read(now, "$.groups[?(@.place=='Uzaktan')].people[*]")).contains("Çalışan plan" + n);
        // Kayıt silinince haftalık düzene dönülür
        String back = body(as(who, put("/api/staff/places"), "{\"personId\":" + w[1] + ",\"days\":[\"" + today + "\"],\"placeId\":null}"));
        assertThat(JsonPath.<List<Boolean>>read(back, "$.people[?(@.personId==" + w[1] + ")].days[?(@.day=='" + today + "')].own")).containsExactly(false);

        // Bordro verileri: ücret izni olmayan göremez; kimlik numarası 11 rakamdır
        assertThat(as(who, get("/api/staff/payroll/2026-03"), null).getStatus()).isEqualTo(403);
        assertThat(send(put("/api/staff/payroll/person/" + w[1]), "{\"identityNo\":\"123\",\"salary\":30000,\"salaryKind\":\"NET\"}").getStatus()).isEqualTo(400);
        ok(put("/api/staff/payroll/person/" + w[1]), "{\"identityNo\":\"12345678901\",\"sgkNo\":\"S-1\",\"iban\":\"tr12 0001\",\"salary\":30000,\"salaryKind\":\"NET\"}");
        long unpaid = jdbc.sql("select id from definition where kind = 'LEAVE_TYPE' and behavior = 'UNPAID' limit 1").query(Long.class).optional()
                .orElseGet(() -> jdbc.sql("insert into definition (kind, name, behavior, sort, active) values ('LEAVE_TYPE', 'Ücretsiz izin', 'UNPAID', 9, true) returning id").query(Long.class).single());
        // 2 ve 3 Mart 2026 pazartesi ve salıdır
        ok(post("/api/staff/leaves"), "{\"personId\":" + w[1] + ",\"typeId\":" + unpaid + ",\"fromDay\":\"2026-03-02\",\"toDay\":\"2026-03-03\",\"halfDay\":false}");
        String data = ok(post("/api/staff/payroll/items"), "{\"personId\":" + w[1] + ",\"month\":\"2026-03\",\"typeId\":" + definition("Prim") + ",\"amount\":1500,\"note\":\"Mart primi\"}");
        ok(post("/api/staff/payroll/items"), "{\"personId\":" + w[1] + ",\"month\":\"2026-03\",\"typeId\":" + definition("Avans") + ",\"amount\":400}");
        data = ok(get("/api/staff/payroll/2026-03"), null);
        Object row = JsonPath.<List<Object>>read(data, "$.rows[?(@.personId==" + w[1] + ")]").get(0);
        assertThat(JsonPath.<String>read(row, "$.identityNo")).isEqualTo("12345678901");
        assertThat(JsonPath.<String>read(row, "$.iban")).as("boşluksuz ve büyük harf").isEqualTo("TR120001");
        assertThat(JsonPath.<Number>read(row, "$.unpaidDays").doubleValue()).isEqualTo(2);
        assertThat(JsonPath.<Number>read(row, "$.earn").doubleValue()).isEqualTo(1500);
        assertThat(JsonPath.<Number>read(row, "$.cut").doubleValue()).isEqualTo(400);
        Object bare = JsonPath.<List<Object>>read(data, "$.rows[?(@.personId==" + other + ")]").get(0);
        assertThat(JsonPath.<List<String>>read(bare, "$.warnings")).contains("Kimlik numarası yazılmamış", "Ücret yazılmamış");

        // Dosya: dört liste ve okuma notu; özet satırında çalışan ve kimlik numarası
        MockHttpServletResponse file = send(get("/api/staff/payroll/2026-03/file"), null);
        assertThat(file.getStatus()).isEqualTo(200);
        List<String> names = new ArrayList<>();
        String summary = "";
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(file.getContentAsByteArray()), StandardCharsets.UTF_8)) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                names.add(e.getName());
                String text = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                if (e.getName().startsWith("1-")) summary = text;
            }
        }
        assertThat(names).containsExactly("1-bordro-ozeti.csv", "2-izinler.csv", "3-ek-odeme-ve-kesintiler.csv", "4-gunluk-puantaj.csv", "OKUBENI.txt");
        assertThat(summary).contains("Çalışan plan" + n).contains("12345678901").contains("Ücretsiz izin (gün)");
        assertThat(jdbc.sql("select count(*) from audit_event where detail like 'Bordro verileri indirildi%'").query(Long.class).single()).isPositive();
    }

    @Test
    void iseAlimBasvurudanCalisana() throws Exception {
        ok(put("/api/modules/isealim"), "{\"open\":true}");
        try {
            String opening = ok(post("/api/recruit/openings"), "{\"title\":\"Saha teknisyeni " + n + "\",\"headcount\":2,\"description\":\"Ehliyetli\",\"formOpen\":true}");
            long oid = num(opening, "$.id");
            String key = JsonPath.read(opening, "$.formKey");
            assertThat(JsonPath.<String>read(opening, "$.no")).startsWith("POZ-");
            ok(put("/api/recruit/notice"), "{\"text\":\"Bilgileriniz başvurunuz için saklanır.\"}");
            String info = anon(get("/api/public/recruit/" + key), null).getContentAsString(StandardCharsets.UTF_8);
            assertThat(JsonPath.<String>read(info, "$.title")).isEqualTo("Saha teknisyeni " + n);
            assertThat(JsonPath.<String>read(info, "$.notice")).contains("saklanır");

            String form = "{\"name\":\"Aday Deneme " + n + "\",\"email\":\"aday" + n + "@ornek.test\",\"phone\":\"0500 000 00 00\",\"note\":\"Üç yıl deneyim\",\"consent\":%s,\"website\":\"%s\"}";
            assertThat(anon(post("/api/public/recruit/" + key), form.formatted("false", "")).getStatus()).as("açık rıza olmadan başvuru alınmaz").isEqualTo(422);
            assertThat(anon(post("/api/public/recruit/" + key), form.formatted("true", "http://x")).getStatus()).as("robot sessizce yok sayılır").isEqualTo(200);
            assertThat(num(ok(get("/api/recruit/candidates/page?openingId=" + oid), null), "$.total")).isZero();
            assertThat(anon(post("/api/public/recruit/" + key), form.formatted("true", "")).getStatus()).isEqualTo(200);
            assertThat(anon(post("/api/public/recruit/" + key), form.formatted("true", "")).getStatus()).as("aynı adresle ikinci başvuru").isEqualTo(422);

            String page = ok(get("/api/recruit/candidates/page?openingId=" + oid), null);
            assertThat(num(page, "$.total")).isEqualTo(1);
            long cid = num(page, "$.rows[0].id");
            assertThat(JsonPath.<Boolean>read(page, "$.rows[0].fromForm")).isTrue();
            assertThat(JsonPath.<String>read(page, "$.rows[0].stage")).isEqualTo("Başvuru");
            String moved = ok(put("/api/recruit/candidates/" + cid + "/stage"), "{\"stageId\":" + definition("Mülakat") + "}");
            assertThat(JsonPath.<String>read(moved, "$.candidate.stage")).isEqualTo("Mülakat");
            assertThat(JsonPath.<String>read(moved, "$.consentAt")).as("rızanın zamanı saklanır").isNotBlank();

            // İşe al: çalışan kartı açılır, görev pozisyonun adıdır
            String hired = ok(post("/api/recruit/candidates/" + cid + "/hire"), "{\"startedOn\":\"" + today + "\"}");
            assertThat(JsonPath.<String>read(hired, "$.candidate.status")).isEqualTo("HIRED");
            long person = num(hired, "$.personId");
            assertThat(jdbc.sql("select title from person where id = :p").param("p", person).query(String.class).single()).isEqualTo("Saha teknisyeni " + n);
            assertThat(send(post("/api/recruit/candidates/" + cid + "/reopen"), null).getStatus()).as("işe alım geri alınmaz").isEqualTo(422);
            assertThat(num(ok(get("/api/recruit/openings/" + oid), null), "$.hired")).isEqualTo(1);
            assertThat(send(delete("/api/recruit/openings/" + oid), null).getStatus()).as("adayı olan pozisyon silinmez").isEqualTo(422);

            // Pozisyon kapanınca form da kapanır
            ok(post("/api/recruit/openings/" + oid + "/close"), null);
            assertThat(anon(get("/api/public/recruit/" + key), null).getStatus()).isEqualTo(404);
        } finally {
            ok(put("/api/modules/isealim"), "{\"open\":false}");
        }
    }

    @Test
    void performansDegerlendirmesi() throws Exception {
        ok(put("/api/modules/performans"), "{\"open\":true}");
        try {
            long[] w = worker("perf", "performans");
            String who = "perf" + n;
            String view = ok(post("/api/reviews/cycles"), "{\"name\":\"2026 ikinci yarı " + n + "\",\"fromDay\":\"2026-07-01\",\"toDay\":\"2026-12-31\",\"goalShare\":50}");
            long cycle = num(view, "$.cycle.id");
            long review = ((Number) JsonPath.<List<Object>>read(view, "$.reviews[?(@.personId==" + w[1] + ")].id").get(0)).longValue();
            assertThat(as(who, post("/api/reviews/cycles"), "{\"name\":\"x\",\"fromDay\":\"2026-01-01\",\"toDay\":\"2026-06-30\"}").getStatus()).as("dönemi izni olan açar").isEqualTo(403);

            // Değerlendiren hedef yazar ve puanlar
            String d = ok(post("/api/reviews/" + review + "/goals"), "{\"title\":\"Aylık 40 servis\",\"weight\":2,\"target\":\"40\"}");
            long goal = num(d, "$.goals[0].id");
            ok(put("/api/reviews/" + review + "/goals/" + goal), "{\"title\":\"Aylık 40 servis\",\"weight\":2,\"target\":\"40\",\"score\":4}");
            long criterion = definition("İş kalitesi");
            ok(put("/api/reviews/" + review), "{\"summary\":\"İyi bir dönemdi\",\"scores\":[{\"criterionId\":" + criterion + ",\"score\":2,\"note\":\"Dikkat\"}]}");

            // Çalışan: hedefini görür, puanı ve yorumu paylaşılmadan görmez; kendi değerlendirmesini yazar, puan veremez
            String own = body(as(who, get("/api/reviews/" + review), null));
            assertThat(JsonPath.<Object>read(own, "$.goals[0].score")).isNull();
            assertThat(JsonPath.<Object>read(own, "$.summary")).isNull();
            assertThat(JsonPath.<Boolean>read(own, "$.canSelf")).isTrue();
            assertThat(JsonPath.<Boolean>read(own, "$.canEdit")).isFalse();
            body(as(who, put("/api/reviews/" + review + "/self"), "{\"selfNote\":\"Hedefi tutturdum\",\"results\":[{\"goalId\":" + goal + ",\"result\":\"42 servis\"}]}"));
            assertThat(as(who, put("/api/reviews/" + review), "{\"summary\":\"harika\"}").getStatus()).isEqualTo(403);
            assertThat(as(who, post("/api/reviews/" + review + "/done"), null).getStatus()).isEqualTo(403);
            String list = body(as(who, get("/api/reviews/cycles/" + cycle), null));
            assertThat(JsonPath.<List<Object>>read(list, "$.reviews")).as("yalnızca kendi satırı").hasSize(1);

            // Tamamla ve paylaş: puan = 4 x %50 + 2 x %50
            String done = ok(post("/api/reviews/" + review + "/done"), null);
            assertThat(dbl(done, "$.review.score")).isEqualTo(3.0);
            assertThat(JsonPath.<String>read(done, "$.goals[0].result")).isEqualTo("42 servis");
            String shared = body(as(who, get("/api/reviews/" + review), null));
            assertThat(JsonPath.<Boolean>read(shared, "$.shared")).isTrue();
            assertThat(dbl(shared, "$.review.score")).isEqualTo(3.0);
            assertThat(JsonPath.<String>read(shared, "$.summary")).isEqualTo("İyi bir dönemdi");
            assertThat(send(put("/api/reviews/" + review), "{\"summary\":\"değişti\"}").getStatus()).as("tamamlanan değişmez").isEqualTo(422);
            assertThat(send(delete("/api/reviews/cycles/" + cycle), null).getStatus()).isEqualTo(422);
        } finally {
            ok(put("/api/modules/performans"), "{\"open\":false}");
        }
    }

    @Test
    void satisNoktasindaBekleyenSatisBirKezYazilir() throws Exception {
        long p = product("POSB", 100);
        ok(post("/api/products/" + p + "/receive"), "{\"qty\":5,\"unitCost\":40}");
        long cash = definition("Nakit");
        String at = Instant.now().minus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS).toString();
        String sale = "{\"methodId\":" + cash + ",\"invoice\":false,\"clientKey\":\"bekleyen-" + n + "\",\"soldAt\":\"" + at + "\",\"lines\":[{\"productId\":" + p + ",\"qty\":1,\"unitPrice\":100,\"vatRate\":20}]}";
        String first = ok(post("/api/pos/sales"), sale);
        // Cevap yolda kaybolmuş olsun: aynı satış yeniden gönderilir, ikinci kez yazılmaz
        String again = ok(post("/api/pos/sales"), sale);
        assertThat(JsonPath.<String>read(again, "$.saleNo")).isEqualTo(JsonPath.<String>read(first, "$.saleNo"));
        assertThat(stock(p)).isEqualTo(4);
        assertThat(jdbc.sql("select count(*) from pos_sale where client_key = :k").param("k", "bekleyen-" + n).query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("select cast(sold_at at time zone 'Europe/Istanbul' as date) from pos_sale where client_key = :k").param("k", "bekleyen-" + n).query(LocalDate.class).single())
                .as("satış cihazda yapıldığı güne yazılır").isEqualTo(Instant.parse(at).atZone(java.time.ZoneId.of("Europe/Istanbul")).toLocalDate());
    }

    @Test
    void uretimdeAdimSureVeFire() throws Exception {
        ok(put("/api/modules/uretim"), "{\"open\":true}");
        try {
            steps();
        } finally {
            ok(put("/api/modules/uretim"), "{\"open\":false}");
        }
    }

    private void steps() throws Exception {
        long wood = product("KER", 0), table = product("SEH", 2000);
        ok(post("/api/products/" + wood + "/receive"), "{\"qty\":30,\"unitCost\":50}");
        String centers = ok(post("/api/production/centers"), "{\"name\":\"Montaj " + n + "\",\"hourlyCost\":200}");
        long center = ((Number) JsonPath.<List<Object>>read(centers, "$[?(@.name=='Montaj " + n + "')].id").get(0)).longValue();
        String bom = ok(post("/api/production/boms"), "{\"productId\":" + table + ",\"outputQty\":1,\"extraCost\":0,\"lines\":[{\"productId\":" + wood + ",\"qty\":4}],"
                + "\"steps\":[{\"name\":\"Kesim\",\"minutes\":10},{\"name\":\"Montaj\",\"workCenterId\":" + center + ",\"minutes\":15}]}");
        assertThat(dbl(bom, "$.makeable")).as("30 tahtadan 7 masa çıkar").isEqualTo(7);
        assertThat(JsonPath.<List<Object>>read(bom, "$.steps")).hasSize(2);

        String order = ok(post("/api/production"), "{\"bomId\":" + num(bom, "$.id") + ",\"qty\":4}");
        long id = num(order, "$.order.id");
        assertThat(dbl(order, "$.steps[1].plannedMin")).as("4 adet x 15 dakika").isEqualTo(60);
        long cut = num(order, "$.steps[0].id"), assemble = num(order, "$.steps[1].id");
        assertThat(JsonPath.<Boolean>read(order, "$.steps[1].ready")).as("önceki adım bitmeden hazır değil").isFalse();
        assertThat(JsonPath.<List<Number>>read(ok(get("/api/production/floor"), null), "$[*].id")).extracting(Number::longValue).contains(cut, assemble);

        // İlk adım başlayınca emir de başlar; süre saatten tutulur
        String run = ok(post("/api/production/steps/" + cut + "/start"), null);
        assertThat(JsonPath.<String>read(run, "$.order.status")).isEqualTo("STARTED");
        ok(post("/api/production/steps/" + cut + "/done"), null);
        ok(post("/api/production/steps/" + assemble + "/start"), null);
        jdbc.sql("update production_step set started_at = now() - interval '30 minutes' where id = :id").param("id", assemble).update();
        String paused = ok(post("/api/production/steps/" + assemble + "/pause"), null);
        assertThat(dbl(paused, "$.steps[1].spentMin")).isBetween(29.9, 30.5);
        assertThat(dbl(paused, "$.laborCost")).as("yarım saat x 200 ₺").isBetween(99.0, 102.0);

        // 3 sağlam, 1 fire: dört masalık malzeme (16 tahta) harcanır, maliyeti üç sağlam masaya dağılır
        String done = ok(post("/api/production/" + id + "/done"), "{\"qty\":3,\"scrap\":1}");
        assertThat(stock(wood)).isEqualTo(14);
        assertThat(stock(table)).isEqualTo(3);
        assertThat(dbl(done, "$.order.unitCost")).as("16 x 50 / 3").isEqualTo(266.6667);
        assertThat(dbl(done, "$.scrapQty")).isEqualTo(1);
        assertThat(JsonPath.<List<String>>read(done, "$.steps[*].status")).containsOnly("DONE");
        assertThat(JsonPath.<List<String>>read(ok(get("/api/production/board"), null), "$[?(@.id==" + id + ")].status")).containsExactly("DONE");

        // Eksik malzeme: 5 masa için 20 tahta gerekir, stokta 14 var
        long second = num(ok(post("/api/production"), "{\"bomId\":" + num(bom, "$.id") + ",\"qty\":5}"), "$.order.id");
        Object shortage = JsonPath.<List<Object>>read(ok(get("/api/production/shortage"), null), "$[?(@.productId==" + wood + ")]").get(0);
        assertThat(JsonPath.<Number>read(shortage, "$.missing").doubleValue()).isEqualTo(6);
        // Gerçekte kullanılan malzeme elle yazılır: 2 masa için 9 tahta
        ok(put("/api/production/" + second), "{\"bomId\":" + num(bom, "$.id") + ",\"qty\":2}");
        ok(post("/api/production/" + second + "/done"), "{\"uses\":[{\"productId\":" + wood + ",\"qty\":9}]}");
        assertThat(stock(wood)).isEqualTo(5);
        assertThat(send(delete("/api/production/centers/" + center), null).getStatus()).as("kullanılmış istasyon silinmez").isEqualTo(422);
    }

    @Test
    void depoIsleri() throws Exception {
        long p = product("DEP", 300);
        ok(post("/api/products/" + p + "/receive"), "{\"qty\":10,\"unitCost\":100}");
        // Bekleyen mal kabulü: verilmiş sipariş
        long supplier = supplier("Depo Tedarik");
        long po = num(ok(post("/api/purchase-orders"), "{\"supplierId\":" + supplier + ",\"lines\":[{\"productId\":" + p + ",\"qty\":6,\"unitPrice\":90,\"vatRate\":20}]}"), "$.order.id");
        ok(post("/api/purchase-orders/" + po + "/send"), null);
        String board = ok(get("/api/warehouse/board"), null);
        assertThat(JsonPath.<List<Number>>read(board, "$.inbound[*].id")).extracting(Number::longValue).contains(po);
        String receiving = ok(get("/api/warehouse/receiving/" + po), null);
        assertThat(dbl(receiving, "$.lines[0].left")).isEqualTo(6);
        assertThat(JsonPath.<String>read(receiving, "$.lines[0].sku")).isEqualTo("DEP" + n);

        // Hareketsiz stok: yeni giren ürün sayılmaz; girişi eskiyse ve hiç çıkışı yoksa sayılır
        assertThat(JsonPath.<List<Number>>read(ok(get("/api/warehouse/idle"), null), "$[*].id")).extracting(Number::longValue).doesNotContain(p);
        jdbc.sql("update stock_move set created_at = now() - interval '200 days' where product_id = :p").param("p", p).update();
        assertThat(JsonPath.<List<Number>>read(ok(get("/api/warehouse/idle"), null), "$[*].id")).extracting(Number::longValue).contains(p);

        // Sevk bekleyen satış ve toplama listesi (sevk özelliği açıkken)
        ok(put("/api/features/sevk"), "{\"open\":true}");
        try {
            long c = customer("Depo Müşteri");
            String sale = ok(post("/api/sales"), "{\"customerId\":" + c + ",\"quote\":false,\"moveStock\":true,\"lines\":[{\"productId\":" + p + ",\"qty\":4,\"unitPrice\":300,\"vatRate\":20}]}");
            long sid = num(sale, "$.sale.id");
            assertThat(JsonPath.<List<Number>>read(ok(get("/api/warehouse/board"), null), "$.outbound[*].id")).extracting(Number::longValue).contains(sid);
            String pick = ok(get("/api/warehouse/picking?ids=" + sid), null);
            assertThat(dbl(pick, "$[0].qty")).isEqualTo(4);
            long line = num(pick, "$[0].parts[0].lineId");
            ok(post("/api/sales/" + sid + "/deliveries"), "{\"date\":\"" + today + "\",\"lines\":[{\"lineId\":" + line + ",\"qty\":4}]}");
            assertThat(JsonPath.<List<Number>>read(ok(get("/api/warehouse/board"), null), "$.outbound[*].id")).extracting(Number::longValue).as("teslim edilen sevk beklemez").doesNotContain(sid);
        } finally {
            ok(put("/api/features/sevk"), "{\"open\":false}");
        }
    }
}
