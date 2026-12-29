package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.derli.security.TwoFactor;
import com.derli.settings.DataExport;
import com.derli.tenant.StatusController;
import com.jayway.jsonpath.JsonPath;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** İki adımlı giriş, denetim kaydı, veri dışa aktarımı ve durum sayfası. */
class SecurityExtrasTests extends Api {
    @Autowired DataExport export;
    @Autowired StatusController status;

    /** Gerçek oturumla istek: giriş ekranından girmiş kullanıcı gibi. */
    private MockHttpServletResponse as(MockHttpSession session, MockHttpServletRequestBuilder req, String json) throws Exception {
        req.with(csrf());
        if (session != null) req.session(session);
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return mvc.perform(req).andReturn().getResponse();
    }

    private MockHttpSession session;

    private MockHttpServletResponse login(String user, String code) throws Exception {
        var result = mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + user + "\",\"password\":\"test-sifre-1\"" + (code == null ? "" : ",\"code\":\"" + code + "\"") + "}")).andReturn();
        session = (MockHttpSession) result.getRequest().getSession(false);
        return result.getResponse();
    }

    private void user(String name) {
        jdbc.sql("insert into app_user (username, password_hash, full_name, role, active) select :u, password_hash, :f, 'ADMIN', true from app_user where username = 'admin'").param("u", name).param("f", "Deneme " + name).update();
    }

    @Test
    void ikiAdimliGirisVeDenetimKaydi() throws Exception {
        String ali = "ikiadim" + n, veli = "kurmayan" + n;
        user(ali);
        user(veli);
        assertThat(login(ali, null).getStatus()).isEqualTo(200);
        MockHttpSession mine = session;
        assertThat(as(mine, get("/api/auth/me"), null).getContentAsString()).contains("\"twoFactor\":\"OFF\"");
        String secret = JsonPath.read(as(mine, post("/api/auth/two-factor/start"), null).getContentAsString(), "$.secret");
        byte[] key = TwoFactor.base32(secret);
        long step = System.currentTimeMillis() / 30_000;
        assertThat(as(mine, post("/api/auth/two-factor/confirm"), "{\"code\":\"000000\"}").getStatus()).as("yanlış kodla açılmaz").isEqualTo(422);
        var confirmed = as(mine, post("/api/auth/two-factor/confirm"), "{\"code\":\"" + TwoFactor.totp(key, step) + "\"}");
        assertThat(confirmed.getStatus()).as(confirmed.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        List<String> codes = JsonPath.read(confirmed.getContentAsString(), "$.codes");
        assertThat(codes).hasSize(10);
        assertThat(as(mine, get("/api/auth/me"), null).getContentAsString()).contains("\"twoFactor\":\"ON\"");

        // Artık şifre tek başına yetmez
        var half = login(ali, null);
        assertThat(half.getStatus()).as("kod istenir").isEqualTo(428);
        assertThat(as(session, get("/api/customers/page"), null).getStatus()).as("kod yazılmadan oturum açılmaz").isEqualTo(401);
        assertThat(login(ali, "123456").getStatus()).isEqualTo(401);
        assertThat(login(ali, TwoFactor.totp(key, step)).getStatus()).as("kullanılmış kod bir daha geçmez").isEqualTo(401);
        assertThat(login(ali, TwoFactor.totp(key, step + 1)).getStatus()).isEqualTo(200);
        assertThat(login(ali, codes.get(0)).getStatus()).as("yedek kod").isEqualTo(200);
        MockHttpSession second = session;
        assertThat(login(ali, codes.get(0)).getStatus()).as("yedek kod tek kullanımlıktır").isEqualTo(401);

        // Zorunlu tutulunca kurmamış kullanıcı yalnızca kurulum ekranına erişir
        try {
            assertThat(as(second, put("/api/auth/two-factor/policy"), "{\"required\":true}").getStatus()).isEqualTo(200);
            assertThat(login(veli, null).getStatus()).isEqualTo(200);
            assertThat(as(session, get("/api/auth/me"), null).getContentAsString()).contains("\"twoFactor\":\"MUST\"");
            assertThat(as(session, get("/api/customers/page"), null).getStatus()).isEqualTo(403);
            assertThat(as(session, post("/api/auth/two-factor/start"), null).getStatus()).isEqualTo(200);
            assertThat(as(second, post("/api/auth/two-factor/off"), "{\"password\":\"test-sifre-1\"}").getStatus()).as("zorunluyken kapatılamaz").isEqualTo(422);
        } finally {
            jdbc.sql("update app_settings set two_factor_required = false").update();
        }

        // Telefonunu kaybedenin iki adımlı girişini yönetici sıfırlar
        long id = jdbc.sql("select id from app_user where username = :u").param("u", ali).query(Long.class).single();
        ok(post("/api/users/" + id + "/two-factor/reset"), null);
        assertThat(login(ali, null).getStatus()).isEqualTo(200);

        String audit = ok(get("/api/audit/page").param("q", ali), null);
        assertThat(audit).contains("Hatalı giriş").contains("Doğrulama kodu hatalı").contains("İki adımlı giriş açıldı").contains("\"kind\":\"Giriş\"").contains("iki adımlı girişi sıfırlandı");
        // Yönetim uçlarındaki değişiklik kendiliğinden yazılır
        ok(post("/api/definitions"), "{\"kind\":\"UNIT\",\"name\":\"Denetim birimi " + n + "\",\"sort\":9,\"active\":true}");
        assertThat(ok(get("/api/audit/page").param("kind", "Yönetim"), null)).contains("Tanım listeleri: eklendi");
        // Kayıt geçmişi de aynı ekranda okunur
        assertThat(num(ok(get("/api/audit/changes"), null), "$.total")).isGreaterThanOrEqualTo(0);
    }

    @Test
    void butunVeriTekDosyadaIner() throws Exception {
        long c = customer("Dışa Aktarım; Noktalı Müşteri");
        MockHttpServletResponse r = send(get("/api/export/all"), null);
        assertThat(r.getStatus()).isEqualTo(200);
        Map<String, String> files = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(r.getContentAsByteArray()), StandardCharsets.UTF_8)) {
            for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) files.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
        }
        assertThat(files).containsKey("OKUBENI.txt");
        String customers = files.get("tablolar/musteriler (customer).csv");
        assertThat(customers).contains("\"Dışa Aktarım; Noktalı Müşteri " + n + "\"");
        assertThat(customers.lines().findFirst().orElseThrow()).contains("id;").doesNotContain("search");
        String users = files.get("tablolar/kullanicilar (app_user).csv");
        assertThat(users.lines().findFirst().orElseThrow()).contains("username").doesNotContain("password").doesNotContain("totp_secret");

        // KURAL: veritabanındaki her tablo dosyadadır. Yeni tablo kendiliğinden girer; burada yalnızca gerçekten girdiği denetlenir.
        List<String> tables = jdbc.sql("select table_name from information_schema.tables where table_schema = current_schema() and table_type = 'BASE TABLE'").query(String.class).list();
        for (String t : tables) {
            if (DataExport.SKIPPED.contains(t)) continue;
            assertThat(files.keySet()).as("dışa aktarımda eksik tablo: " + t).anyMatch(f -> f.equals("tablolar/" + t + ".csv") || f.endsWith("(" + t + ").csv"));
        }
        // Dışarıda bırakılanlar bilerek bırakılmıştır. Bu liste değiştiyse yeni bir tablo ya da sütun kendiliğinden gizli sayılmıştır:
        // gerçekten şifre ya da anahtarsa buraya eklenir, değilse sütunun adı değiştirilir. Veritabanı dışında veri tutan yeni bir şey
        // yazıldıysa (dosya, başka veritabanı) DataExport'a elle eklenir.
        assertThat(export.left()).containsExactlyInAnyOrder(LEFT);
        assertThat(num(ok(get("/api/audit/page").param("kind", "Dışa aktarım"), null), "$.total")).isGreaterThan(0);
        assertThat(c).isPositive();
    }

    private static final String[] LEFT = {"flyway_schema_history", "password_reset", "login_code", "uptime_day",
            "app_user.password_hash", "app_user.totp_secret", "api_key.token_hash", "assistant_config.api_key", "automation_rule.secret", "customer_portal.token", "help_request.token",
            "einvoice_config.secret", "sales_channel.api_key", "sales_channel.secret", "sales_channel.token", "google_profile.access_enc", "google_profile.refresh_enc",
            "jira_settings.token_enc", "jira_settings.access_enc", "jira_settings.refresh_enc", "mail_settings.password_enc",
            "oauth_code.code_hash", "oauth_grant.access_hash", "oauth_grant.refresh_hash", "signup_request.token", "signup_request.password_hash"};

    @Test
    void durumSayfasiVeMetinler() throws Exception {
        status.beat();
        String s = anon(get("/api/public/status"), null).getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<List<Object>>read(s, "$.days")).hasSize(90);
        assertThat(dbl(s, "$.percent")).isGreaterThan(0);
        ok(post("/api/firms/status"), "{\"kind\":\"INCIDENT\",\"title\":\"Deneme kesintisi " + n + "\",\"body\":\"İnceleniyor\"}");
        s = anon(get("/api/public/status"), null).getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<Boolean>read(s, "$.open")).isTrue();
        long id = ((Number) JsonPath.<List<Object>>read(s, "$.notices[?(@.title=='Deneme kesintisi " + n + "')].id").get(0)).longValue();
        ok(post("/api/firms/status/" + id + "/end"), null);
        ok(put("/api/firms/status/" + id), "{\"kind\":\"INCIDENT\",\"title\":\"Deneme kesintisi " + n + "\",\"body\":\"Giderildi\",\"endsAt\":\"2020-01-01T00:00:00Z\",\"startsAt\":\"2019-12-31T00:00:00Z\"}");
        ok(delete("/api/firms/status/" + id), null);

        ok(put("/api/firms/legal"), "{\"terms\":null,\"privacy\":null,\"email\":null,\"phone\":null,\"sla\":\"Taahhüt metni\",\"dpa\":\"Veri işleme metni\"}");
        assertThat(anon(get("/api/public/legal"), null).getContentAsString(StandardCharsets.UTF_8)).contains("Taahhüt metni").contains("Veri işleme metni");
        ok(put("/api/firms/legal"), "{\"terms\":null,\"privacy\":null,\"email\":null,\"phone\":null,\"sla\":null,\"dpa\":null}");
    }
}
