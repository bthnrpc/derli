package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

/** Firma başına ayrı veritabanı: kayıt, yönlendirme ve firmalar arası yalıtım. */
@SpringBootTest(properties = {"derli.admin-password=test-sifre-1", "derli.tenancy.enabled=true", "derli.tenancy.domain=derli.test", "derli.tenancy.signup-code=davet", "derli.paid-modules=servis", "derli.tenancy.verify-email=false", "derli.tenancy.trial-days=10", "derli.ai.key=kurulum-anahtari"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class TenancyTests {
    @Autowired MockMvc mvc;
    @Autowired org.springframework.jdbc.core.simple.JdbcClient jdbc;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder encoder;
    @Autowired com.derli.tenant.Tenants tenants;

    private MockHttpServletResponse call(String host, MockHttpSession session, String method, String path, String json) throws Exception {
        var req = (method.equals("GET") ? get(path) : method.equals("PUT") ? put(path) : post(path)).with(r -> { r.setServerName(host); return r; });
        if (session != null) req.session(session);
        if (!method.equals("GET")) req.with(csrf());
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return mvc.perform(req).andReturn().getResponse();
    }

    private MockHttpSession login(String host, String user, String password) throws Exception {
        // Oturumu giriş isteği açar, tarayıcıdaki gibi; önceden açılmış boş oturum kullanılmaz
        var result = mvc.perform(post("/api/auth/login").with(r -> { r.setServerName(host); return r; }).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + user + "\",\"password\":\"" + password + "\"}")).andReturn();
        assertThat(result.getResponse().getStatus()).as(host + " girişi: " + result.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    @Test
    void herFirmaKendiVeritabanindaYasar() throws Exception {
        String signup = "{\"company\":\"%s\",\"slug\":\"%s\",\"fullName\":\"Kurucu\",\"username\":\"kurucu\",\"password\":\"deneme-1234\",\"code\":\"%s\"}";
        assertThat(JsonPath.<Boolean>read(call("derli.test", null, "GET", "/api/signup/info", null).getContentAsString(), "$.open")).isTrue();
        assertThat(call("derli.test", null, "POST", "/api/signup", signup.formatted("Alfa Büro", "alfa", "yanlis")).getStatus()).as("kayıt kodu şart").isEqualTo(422);
        assertThat(call("derli.test", null, "POST", "/api/signup", signup.formatted("Alfa Büro", "alfa", "davet")).getStatus()).isEqualTo(200);
        assertThat(call("derli.test", null, "POST", "/api/signup", signup.formatted("Beta Teknik", "beta", "davet")).getStatus()).isEqualTo(200);
        assertThat(call("derli.test", null, "POST", "/api/signup", signup.formatted("Kopya", "alfa", "davet")).getStatus()).as("aynı adres iki kez alınamaz").isEqualTo(422);
        assertThat(call("alfa.derli.test", null, "POST", "/api/signup", signup.formatted("İç içe", "gama", "davet")).getStatus()).as("firma adresinden firma açılmaz").isEqualTo(404);
        assertThat(call("yok.derli.test", null, "GET", "/api/auth/csrf", null).getStatus()).as("olmayan firma").isEqualTo(404);
        assertThat(JsonPath.<Boolean>read(call("alfa.derli.test", null, "GET", "/api/signup/info", null).getContentAsString(), "$.open")).isFalse();

        // Her firma kendi kullanıcısıyla, kendi adresinden girer
        MockHttpSession alfa = login("alfa.derli.test", "kurucu", "deneme-1234");
        MockHttpSession beta = login("beta.derli.test", "kurucu", "deneme-1234");
        MockHttpSession ana = login("derli.test", "admin", "test-sifre-1");
        assertThat(call("alfa.derli.test", null, "POST", "/api/auth/login", "{\"username\":\"admin\",\"password\":\"test-sifre-1\"}").getStatus()).as("ana kurulumun yöneticisi firmada yoktur").isEqualTo(401);

        // Alfa'nın müşterisini yalnız Alfa görür
        assertThat(call("alfa.derli.test", alfa, "POST", "/api/customers", "{\"title\":\"Alfa'nın müşterisi\",\"withholdingCode\":null,\"paymentDays\":30,\"active\":true}").getStatus()).isEqualTo(200);
        assertThat(JsonPath.<List<String>>read(call("alfa.derli.test", alfa, "GET", "/api/customers", null).getContentAsString(StandardCharsets.UTF_8), "$[*].title")).containsExactly("Alfa'nın müşterisi");
        assertThat(JsonPath.<List<String>>read(call("beta.derli.test", beta, "GET", "/api/customers", null).getContentAsString(StandardCharsets.UTF_8), "$[*].title")).isEmpty();
        assertThat(JsonPath.<List<String>>read(call("derli.test", ana, "GET", "/api/customers", null).getContentAsString(StandardCharsets.UTF_8), "$[*].title")).doesNotContain("Alfa'nın müşterisi");
        assertThat(JsonPath.<String>read(call("alfa.derli.test", alfa, "GET", "/api/settings", null).getContentAsString(StandardCharsets.UTF_8), "$.companyName")).isEqualTo("Alfa Büro");

        // Alfa'da açılan oturum Beta'nın adresinde geçmez; kullanıcı adı aynı olsa bile
        assertThat(call("beta.derli.test", alfa, "GET", "/api/customers", null).getStatus()).as("başka firmanın oturumu").isEqualTo(401);

        // Derlip'e yaz: firma hata bildirir; talep ana adresteki yöneticiye düşer, başka firma göremez, cevap yazana bildirim olarak döner
        MockHttpSession alfa2 = login("alfa.derli.test", "kurucu", "deneme-1234"); // önceki denetim Alfa'nın oturumunu düşürdü
        var wrote = call("alfa.derli.test", alfa2, "POST", "/api/support", "{\"kind\":\"HATA\",\"message\":\"Fatura kesilmiyor\",\"page\":\"/faturalar/3\"}");
        assertThat(wrote.getStatus()).as(wrote.getContentAsString(StandardCharsets.UTF_8) + " " + wrote.getErrorMessage()).isEqualTo(200);
        String ticket = wrote.getContentAsString(StandardCharsets.UTF_8);
        int ticketId = JsonPath.<Integer>read(ticket, "$.ticket.id");
        assertThat(JsonPath.<String>read(ticket, "$.ticket.firm")).isEqualTo("Alfa Büro");
        assertThat(call("alfa.derli.test", alfa2, "POST", "/api/support", "{\"kind\":\"BASKA\",\"message\":\"x\"}").getStatus()).isEqualTo(400);
        assertThat(JsonPath.<List<Object>>read(call("beta.derli.test", beta, "GET", "/api/support", null).getContentAsString(), "$")).isEmpty();
        assertThat(call("beta.derli.test", beta, "GET", "/api/support/" + ticketId, null).getStatus()).as("başka firmanın talebi").isEqualTo(404);
        assertThat(call("alfa.derli.test", alfa2, "GET", "/api/firms/support", null).getStatus()).as("gelen talepler yalnız ana adreste").isEqualTo(404);
        String inbox = call("derli.test", ana, "GET", "/api/firms/support", null).getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<List<String>>read(inbox, "$.tickets[*].message")).contains("Fatura kesilmiyor");
        assertThat(JsonPath.<List<String>>read(call("derli.test", ana, "GET", "/api/notifications", null).getContentAsString(StandardCharsets.UTF_8), "$.items[*].message")).anyMatch(m -> m.contains("Hata bildirimi: Alfa Büro"));
        String answered = call("derli.test", ana, "POST", "/api/firms/support/" + ticketId + "/reply", "{\"body\":\"Düzelttik, yeniden dener misiniz?\"}").getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<String>read(answered, "$.ticket.status")).isEqualTo("ANSWERED");
        String seen = call("alfa.derli.test", alfa2, "GET", "/api/support/" + ticketId, null).getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<String>read(seen, "$.replies[0].body")).isEqualTo("Düzelttik, yeniden dener misiniz?");
        assertThat(JsonPath.<List<String>>read(call("alfa.derli.test", alfa2, "GET", "/api/notifications", null).getContentAsString(StandardCharsets.UTF_8), "$.items[*].link")).contains("/yardim/" + ticketId);
        // Firma yeniden yazınca talep yeniden açılır
        assertThat(JsonPath.<String>read(call("alfa.derli.test", alfa2, "POST", "/api/support/" + ticketId + "/reply", "{\"body\":\"Oldu, teşekkürler\"}").getContentAsString(StandardCharsets.UTF_8), "$.ticket.status")).isEqualTo("OPEN");
        assertThat(JsonPath.<String>read(call("derli.test", ana, "POST", "/api/firms/support/" + ticketId + "/close", null).getContentAsString(StandardCharsets.UTF_8), "$.ticket.status")).isEqualTo("CLOSED");
    }

    @Test
    void firmaKendiModulleriniSecer() throws Exception {
        // Kayıtta sektör paketi seçilir: yazılım ofisi yalnızca projeler ve insan kaynaklarıyla açılır
        assertThat(JsonPath.<List<String>>read(call("derli.test", null, "GET", "/api/signup/info", null).getContentAsString(StandardCharsets.UTF_8), "$.packs[*].key")).contains("teknik-servis", "proje-ofisi");
        String signup = "{\"company\":\"Gama Yazılım\",\"slug\":\"gama\",\"fullName\":\"Kurucu\",\"username\":\"kurucu\",\"password\":\"deneme-1234\",\"code\":\"davet\",\"pack\":\"%s\"}";
        assertThat(call("derli.test", null, "POST", "/api/signup", signup.formatted("yok")).getStatus()).as("olmayan paket").isEqualTo(404);
        assertThat(call("derli.test", null, "POST", "/api/signup", signup.formatted("proje-ofisi")).getStatus()).isEqualTo(200);
        String host = "gama.derli.test";
        MockHttpSession gama = login(host, "kurucu", "deneme-1234");
        assertThat(open(host, gama)).containsExactlyInAnyOrder("proje", "personel", "talep", "firsat");
        // Paket o sektörün hazır tanımlarını da getirir; firma sonradan Ayarlar'dan değiştirir
        assertThat(JsonPath.<List<String>>read(call(host, gama, "GET", "/api/lookup/definitions", null).getContentAsString(StandardCharsets.UTF_8), "$[*].name")).contains("Masraf talebi", "Yazılım ve lisans", "İhale");
        assertThat(call(host, gama, "GET", "/api/plans", null).getStatus()).isEqualTo(200);
        for (String closed : new String[] {"/api/invoices", "/api/products", "/api/finance/accounts", "/api/tickets", "/api/purchases"}) assertThat(call(host, gama, "GET", closed, null).getStatus()).as(closed).isEqualTo(403);
        assertThat(JsonPath.<List<String>>read(call(host, gama, "GET", "/api/auth/me", null).getContentAsString(), "$.modules")).containsExactlyInAnyOrder("proje", "personel", "talep", "firsat");

        // Satışı açınca ihtiyaç duyduğu finans da açılır; satış açıkken finans kapatılamaz. Stok takibi ayrı modüldür: kapalıyken ürün listesi yine vardır
        assertThat(call(host, gama, "PUT", "/api/modules/satis", "{\"open\":true}").getStatus()).isEqualTo(200);
        assertThat(open(host, gama)).containsExactlyInAnyOrder("proje", "personel", "talep", "firsat", "satis", "finans");
        assertThat(call(host, gama, "GET", "/api/products", null).getStatus()).as("ürün ve hizmet listesi stok modülü olmadan da açık").isEqualTo(200);
        assertThat(call(host, gama, "GET", "/api/invoices", null).getStatus()).isEqualTo(200);
        assertThat(call(host, gama, "GET", "/api/purchases", null).getStatus()).as("satınalma ayrı modüldür").isEqualTo(403);
        var refused = call(host, gama, "PUT", "/api/modules/finans", "{\"open\":false}");
        assertThat(refused.getStatus()).isEqualTo(422);
        assertThat(refused.getContentAsString(StandardCharsets.UTF_8)).contains("Satış");
        assertThat(call(host, gama, "PUT", "/api/modules/satis", "{\"open\":false}").getStatus()).isEqualTo(200);
        assertThat(call(host, gama, "PUT", "/api/modules/finans", "{\"open\":false}").getStatus()).isEqualTo(200);
        assertThat(call(host, gama, "GET", "/api/products", null).getStatus()).isEqualTo(403);

        // Ücretli modül anlaşmada yokken açılamaz; ana adresin yöneticisi anlaşmaya ekleyince firma açar
        assertThat(JsonPath.<List<Boolean>>read(call(host, gama, "GET", "/api/modules", null).getContentAsString(), "$.modules[?(@.key == 'servis')].allowed")).containsExactly(false);
        assertThat(call(host, gama, "PUT", "/api/modules/servis", "{\"open\":true}").getStatus()).as("ücretli modül").isEqualTo(422);
        assertThat(call(host, gama, "GET", "/api/modules/firms", null).getStatus()).as("firma, firmaların listesini göremez").isEqualTo(404);
        MockHttpSession ana = login("derli.test", "admin", "test-sifre-1");
        assertThat(JsonPath.<List<String>>read(call("derli.test", ana, "GET", "/api/modules/firms", null).getContentAsString(StandardCharsets.UTF_8), "$[?(@.slug == 'gama')].pack")).containsExactly("proje-ofisi");
        assertThat(call("derli.test", ana, "PUT", "/api/modules/firms/gama", "{\"modules\":[\"servis\",\"proje\"]}").getStatus()).isEqualTo(200);
        assertThat(JsonPath.<List<List<String>>>read(call("derli.test", ana, "GET", "/api/modules/firms", null).getContentAsString(), "$[?(@.slug == 'gama')].paidModules").get(0)).as("yalnızca ücretli olanlar yazılır").containsExactly("servis");
        assertThat(call(host, gama, "PUT", "/api/modules/servis", "{\"open\":true}").getStatus()).isEqualTo(200);
        assertThat(call(host, gama, "GET", "/api/tickets", null).getStatus()).isEqualTo(200);
        // Anlaşmadan çıkan modül firmada kendiliğinden kapanır
        assertThat(call("derli.test", ana, "PUT", "/api/modules/firms/gama", "{\"modules\":[]}").getStatus()).isEqualTo(200);
        assertThat(call(host, gama, "GET", "/api/tickets", null).getStatus()).isEqualTo(403);

        // Sektör paketi sonradan da uygulanır; izinli olmayan modül atlanır
        assertThat(call(host, gama, "POST", "/api/modules/packs/teknik-servis", null).getStatus()).isEqualTo(200);
        assertThat(open(host, gama)).containsExactlyInAnyOrder("satis", "satinalma", "stok", "finans", "talep", "destek");
        assertThat(JsonPath.<List<String>>read(call(host, gama, "GET", "/api/lookup/definitions", null).getContentAsString(StandardCharsets.UTF_8), "$[*].name")).contains("Dış servis ücreti");
    }

    private List<String> open(String host, MockHttpSession session) throws Exception {
        return JsonPath.read(call(host, session, "GET", "/api/modules", null).getContentAsString(), "$.modules[?(@.open == true)].key");
    }

    /** Deneme: yeni firma 10 günlük açılır; süre dolunca yalnız okunur olur, yönetici uzatınca ya da ücretliye alınca açılır. Kapalı firma silinir. */
    @Test
    void denemeSuresiVeFirmaYonetimi() throws Exception {
        String signup = "{\"company\":\"Deneme Ltd\",\"slug\":\"deneme\",\"fullName\":\"Deneyen\",\"username\":\"deneyen\",\"password\":\"deneme-1234\",\"code\":\"davet\",\"email\":\"deneyen@ornek.test\",\"phone\":\"0555\"}";
        assertThat(call("derli.test", null, "POST", "/api/signup", signup).getStatus()).isEqualTo(200);
        MockHttpSession firma = login("deneme.derli.test", "deneyen", "deneme-1234");
        String me = call("deneme.derli.test", firma, "GET", "/api/auth/me", null).getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<Integer>read(me, "$.trial.daysLeft")).isEqualTo(10);
        assertThat(JsonPath.<Boolean>read(me, "$.trial.expired")).isFalse();
        // Deneme sürümündeki firma kurulumun yapay zekâ anahtarını kullanamaz: kutuyu açsa da hazır olmaz, soru sorulamaz
        String ai = call("deneme.derli.test", firma, "PUT", "/api/assistant/config", "{\"enabled\":true,\"accept\":true}").getContentAsString();
        assertThat(JsonPath.<Boolean>read(ai, "$.enabled")).isTrue();
        assertThat(JsonPath.<Boolean>read(ai, "$.ready")).isFalse();
        assertThat(call("deneme.derli.test", firma, "POST", "/api/assistant/ask", "{\"question\":\"Kim var?\"}").getStatus()).isEqualTo(422);
        // Ortak bulutta yapay zekâ adresi olarak iç ağ ve şifresiz adres yazılamaz (sunucunun kendi ağına istek attırılamaz)
        for (String url : java.util.List.of("http://localhost:11434/v1", "https://127.0.0.1/v1", "https://10.0.0.8/v1", "http://example.com/v1"))
            assertThat(call("deneme.derli.test", firma, "PUT", "/api/assistant/config", "{\"provider\":\"openai\",\"baseUrl\":\"" + url + "\",\"model\":\"m\",\"accept\":true}").getStatus()).as(url).isEqualTo(422);
        assertThat(JsonPath.<Boolean>read(me, "$.platform")).isFalse();
        assertThat(JsonPath.<String>read(me, "$.email")).isEqualTo("deneyen@ornek.test");
        String customer = "{\"title\":\"İlk müşteri\",\"paymentDays\":30,\"active\":true}";
        assertThat(call("deneme.derli.test", firma, "POST", "/api/customers", customer).getStatus()).isEqualTo(200);

        // Yönetim yalnızca ana adreste ve yöneticide
        MockHttpSession ana = login("derli.test", "admin", "test-sifre-1");
        assertThat(JsonPath.<Boolean>read(call("derli.test", ana, "GET", "/api/auth/me", null).getContentAsString(), "$.platform")).isTrue();
        assertThat(call("deneme.derli.test", firma, "GET", "/api/firms", null).getStatus()).as("firma kendi adresinden firmaları göremez").isEqualTo(404);
        String list = call("derli.test", ana, "GET", "/api/firms", null).getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<java.util.List<String>>read(list, "$.firms[?(@.slug=='deneme')].status")).containsExactly("TRIAL");
        assertThat(JsonPath.<java.util.List<String>>read(list, "$.firms[?(@.slug=='deneme')].email")).containsExactly("deneyen@ornek.test");
        String detail = call("derli.test", ana, "GET", "/api/firms/deneme", null).getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<Integer>read(detail, "$.usage.customers")).isEqualTo(1);
        assertThat(JsonPath.<Integer>read(detail, "$.usage.users")).isEqualTo(1);

        // Süre doldu: bakılır ama değiştirilemez
        String past = java.time.LocalDate.now().minusDays(1).toString();
        assertThat(call("derli.test", ana, "PUT", "/api/firms/deneme", "{\"status\":\"TRIAL\",\"trialUntil\":\"" + past + "\",\"note\":\"aranacak\"}").getStatus()).isEqualTo(200);
        assertThat(JsonPath.<Boolean>read(call("deneme.derli.test", firma, "GET", "/api/auth/me", null).getContentAsString(), "$.trial.expired")).isTrue();
        assertThat(call("deneme.derli.test", firma, "GET", "/api/customers/page", null).getStatus()).isEqualTo(200);
        var blocked = call("deneme.derli.test", firma, "POST", "/api/customers", customer);
        assertThat(blocked.getStatus()).isEqualTo(403);
        assertThat(blocked.getContentAsString(StandardCharsets.UTF_8)).contains("Deneme süreniz doldu");
        // Ücretliye alınınca açılır, deneme bilgisi kalkar
        assertThat(call("derli.test", ana, "PUT", "/api/firms/deneme", "{\"status\":\"PAID\"}").getStatus()).isEqualTo(200);
        assertThat(call("deneme.derli.test", firma, "POST", "/api/customers", customer).getStatus()).isEqualTo(200);
        assertThat(JsonPath.<Object>read(call("deneme.derli.test", firma, "GET", "/api/auth/me", null).getContentAsString(), "$.trial")).isNull();

        // Paket sınırı: kullanıcı sayısı dolunca yeni kullanıcı açılamaz, sınır büyüyünce açılır; durum değişikliği sınırı silmez
        assertThat(call("derli.test", ana, "PUT", "/api/firms/deneme", "{\"status\":\"PAID\",\"userLimit\":1,\"aiDaily\":5}").getStatus()).isEqualTo(200);
        String firms = call("derli.test", ana, "GET", "/api/firms/deneme", null).getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<Integer>read(firms, "$.firm.userLimit")).isEqualTo(1);
        assertThat(JsonPath.<Integer>read(firms, "$.firm.aiDaily")).isEqualTo(5);
        long anyRole = JsonPath.<Number>read(call("deneme.derli.test", firma, "POST", "/api/roles", "{\"name\":\"Sınır rolü\",\"permissions\":{\"musteri\":\"READ\"},\"perms\":[]}").getContentAsString(StandardCharsets.UTF_8), "$.id").longValue();
        String extra = "{\"username\":\"ikinci\",\"fullName\":\"İkinci Kişi\",\"roleId\":" + anyRole + ",\"active\":true,\"password\":\"uzun-sifre-1\"}";
        var full = call("deneme.derli.test", firma, "POST", "/api/users", extra);
        assertThat(full.getStatus()).isEqualTo(422);
        assertThat(full.getContentAsString(StandardCharsets.UTF_8)).contains("Paketinizde 1 kullanıcı");
        assertThat(JsonPath.<Integer>read(call("deneme.derli.test", firma, "GET", "/api/users/seats", null).getContentAsString(), "$.limit")).isEqualTo(1);
        assertThat(call("derli.test", ana, "PUT", "/api/firms/deneme", "{\"status\":\"PAID\",\"userLimit\":2}").getStatus()).isEqualTo(200);
        assertThat(call("deneme.derli.test", firma, "POST", "/api/users", extra).getStatus()).isEqualTo(200);

        // Açık firma silinmez; kapatılınca adresi çalışmaz, adı yazılarak silinir
        assertThat(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/firms/deneme?confirm=deneme").with(r -> { r.setServerName("derli.test"); return r; }).session(ana).with(csrf())).andReturn().getResponse().getStatus()).isEqualTo(422);
        assertThat(call("derli.test", ana, "PUT", "/api/firms/deneme", "{\"status\":\"CLOSED\"}").getStatus()).isEqualTo(200);
        assertThat(call("deneme.derli.test", null, "GET", "/api/auth/csrf", null).getStatus()).as("kapalı firmanın adresi çalışmaz").isEqualTo(404);
        assertThat(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/firms/deneme?confirm=yanlis").with(r -> { r.setServerName("derli.test"); return r; }).session(ana).with(csrf())).andReturn().getResponse().getStatus()).isEqualTo(422);
        assertThat(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/firms/deneme?confirm=deneme").with(r -> { r.setServerName("derli.test"); return r; }).session(ana).with(csrf())).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(jdbc.sql("select count(*) from pg_database where datname = 'derli_t_deneme'").query(Long.class).single()).isZero();
        assertThat(JsonPath.<java.util.List<String>>read(call("derli.test", ana, "GET", "/api/firms", null).getContentAsString(), "$.firms[*].slug")).doesNotContain("deneme");
    }

    /** E-postadaki bağlantı bekleyen kaydı firmaya çevirir; bağlantı bir kez çalışır, eskiyince çalışmaz. */
    @Test
    void kayitBaglantiylaTamamlanir() throws Exception {
        jdbc.sql("insert into signup_request (token, slug, company, full_name, username, password_hash, email) values ('tok-gecerli', 'onayli', 'Onaylı AŞ', 'Onay Bey', 'onay', :p, 'onay@ornek.test')").param("p", encoder.encode("deneme-1234")).update();
        jdbc.sql("insert into signup_request (token, slug, company, full_name, username, password_hash, email, created_at) values ('tok-eski', 'eskimis', 'Eski AŞ', 'Eski Bey', 'eski', 'x', 'eski@ornek.test', now() - interval '3 days')").update();
        assertThat(call("derli.test", null, "POST", "/api/signup/confirm/yok", null).getStatus()).isEqualTo(422);
        assertThat(call("derli.test", null, "POST", "/api/signup/confirm/tok-eski", null).getStatus()).as("süresi dolmuş").isEqualTo(422);
        var done = call("derli.test", null, "POST", "/api/signup/confirm/tok-gecerli", null);
        assertThat(done.getStatus()).as(done.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        assertThat(JsonPath.<String>read(done.getContentAsString(), "$.host")).isEqualTo("onayli.derli.test");
        assertThat(call("derli.test", null, "POST", "/api/signup/confirm/tok-gecerli", null).getStatus()).as("ikinci tık zarar vermez").isEqualTo(200);
        MockHttpSession firma = login("onayli.derli.test", "onay", "deneme-1234");
        assertThat(JsonPath.<Integer>read(call("onayli.derli.test", firma, "GET", "/api/auth/me", null).getContentAsString(), "$.trial.daysLeft")).isEqualTo(10);
        // Yöneticiye haber gider
        MockHttpSession ana = login("derli.test", "admin", "test-sifre-1");
        assertThat(call("derli.test", ana, "GET", "/api/notifications", null).getContentAsString(StandardCharsets.UTF_8)).contains("Yeni firma kaydı: Onaylı AŞ");
    }

    /** Şifremi unuttum: bağlantı tek kullanımlıktır, firmanın kendi veritabanında durur; bilinmeyen hesapta da aynı cevap döner. */
    @Test
    void sifreBaglantiylaYenilenir() throws Exception {
        String signup = "{\"company\":\"Şifre Ltd\",\"slug\":\"sifreci\",\"fullName\":\"Unutan\",\"username\":\"unutan\",\"password\":\"eski-sifre-1\",\"code\":\"davet\",\"email\":\"unutan@ornek.test\"}";
        assertThat(call("derli.test", null, "POST", "/api/signup", signup).getStatus()).isEqualTo(200);
        assertThat(call("sifreci.derli.test", null, "POST", "/api/auth/forgot", "{\"user\":\"kimse\"}").getStatus()).isEqualTo(200);
        assertThat(call("sifreci.derli.test", null, "POST", "/api/auth/forgot", "{\"user\":\"unutan\"}").getStatus()).as("e-posta gönderilemese de cevap aynıdır").isEqualTo(200);
        MockHttpSession firma = login("sifreci.derli.test", "unutan", "eski-sifre-1");
        // Bağlantıdaki anahtar e-postayla gider; burada özeti bilinen bir anahtar firmanın veritabanına elle konur
        String hash = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest("bilinen-anahtar".getBytes(StandardCharsets.UTF_8)));
        assertThat(call("sifreci.derli.test", firma, "GET", "/api/auth/me", null).getStatus()).isEqualTo(200);
        tenants.<Integer>inFirm("sifreci", db -> db.sql("insert into password_reset (user_id, token_hash, expires_at) select id, :h, now() + interval '1 hour' from app_user where username = 'unutan'").param("h", hash).update());
        Long links = tenants.<Long>inFirm("sifreci", db -> db.sql("select count(*) from password_reset").query(Long.class).single());
        assertThat(links).as("istek de bir bağlantı üretti").isEqualTo(2L);
        assertThat(call("sifreci.derli.test", null, "POST", "/api/auth/reset", "{\"token\":\"yanlis\",\"password\":\"yeni-sifre-1\"}").getStatus()).isEqualTo(422);
        assertThat(call("derli.test", null, "POST", "/api/auth/reset", "{\"token\":\"bilinen-anahtar\",\"password\":\"yeni-sifre-1\"}").getStatus()).as("başka adreste geçmez").isEqualTo(422);
        assertThat(call("sifreci.derli.test", null, "POST", "/api/auth/reset", "{\"token\":\"bilinen-anahtar\",\"password\":\"yeni-sifre-1\"}").getStatus()).isEqualTo(200);
        assertThat(call("sifreci.derli.test", null, "POST", "/api/auth/reset", "{\"token\":\"bilinen-anahtar\",\"password\":\"baska-sifre-1\"}").getStatus()).as("tek kullanımlık").isEqualTo(422);
        login("sifreci.derli.test", "unutan", "yeni-sifre-1");
    }

    /** Ters vekilin sertifika sorusu, koşul metinleri ve hatalı şifre sınırı. */
    @Test
    void sertifikaSorusuKosulMetniVeGirisSiniri() throws Exception {
        String signup = "{\"company\":\"Sınır Ltd\",\"slug\":\"sinirli\",\"fullName\":\"Sınırlı\",\"username\":\"sinir\",\"password\":\"deneme-1234\",\"code\":\"davet\"}";
        assertThat(call("derli.test", null, "POST", "/api/signup", signup).getStatus()).isEqualTo(200);
        // Yalnızca ana adrese ve gerçek firmaya sertifika alınır
        assertThat(call("localhost", null, "GET", "/api/public/tls-check?domain=derli.test", null).getStatus()).isEqualTo(200);
        assertThat(call("localhost", null, "GET", "/api/public/tls-check?domain=sinirli.derli.test", null).getStatus()).isEqualTo(200);
        assertThat(call("localhost", null, "GET", "/api/public/tls-check?domain=uydurma.derli.test", null).getStatus()).isEqualTo(404);
        assertThat(call("localhost", null, "GET", "/api/public/tls-check?domain=a.b.derli.test", null).getStatus()).isEqualTo(404);
        assertThat(call("localhost", null, "GET", "/api/public/tls-check?domain=baska.com", null).getStatus()).isEqualTo(404);

        // Koşul metinlerini ana adresin yöneticisi yazar; firma adresinden de aynı metin okunur
        MockHttpSession ana = login("derli.test", "admin", "test-sifre-1");
        MockHttpSession firma = login("sinirli.derli.test", "sinir", "deneme-1234");
        assertThat(call("sinirli.derli.test", firma, "PUT", "/api/firms/legal", "{\"terms\":\"x\"}").getStatus()).as("firma yöneticisi yazamaz").isEqualTo(404);
        assertThat(call("derli.test", ana, "PUT", "/api/firms/legal", "{\"terms\":\"Koşullar taslağı\",\"privacy\":\"\",\"email\":\"bilgi@derli.test\"}").getStatus()).isEqualTo(200);
        String legal = call("sinirli.derli.test", null, "GET", "/api/public/legal", null).getContentAsString(StandardCharsets.UTF_8);
        assertThat(JsonPath.<String>read(legal, "$.terms")).isEqualTo("Koşullar taslağı");
        assertThat(JsonPath.<Object>read(legal, "$.privacy")).isNull();
        assertThat(JsonPath.<String>read(legal, "$.email")).isEqualTo("bilgi@derli.test");
        // Arama motorları: yalnızca ana adres dizine girer, firma adresi tümüyle kapalıdır; site haritası yayımlanmış koşul sayfasını da sayar
        assertThat(call("derli.test", null, "GET", "/robots.txt", null).getContentAsString()).contains("Allow: /$").contains("Sitemap: http://derli.test/sitemap.xml");
        assertThat(call("sinirli.derli.test", null, "GET", "/robots.txt", null).getContentAsString()).isEqualTo("User-agent: *\nDisallow: /\n");
        assertThat(call("derli.test", null, "GET", "/sitemap.xml", null).getContentAsString()).contains("<loc>http://derli.test/</loc>").contains("/kosullar").doesNotContain("/kvkk");
        assertThat(call("sinirli.derli.test", null, "GET", "/sitemap.xml", null).getStatus()).isEqualTo(404);
        assertThat(call("derli.test", ana, "PUT", "/api/firms/legal", "{}").getStatus()).isEqualTo(200);

        // Sekiz hatalı denemeden sonra doğru şifre de kabul edilmez; başka firmadaki aynı ad etkilenmez
        String bad = "{\"username\":\"sinir\",\"password\":\"yanlis-sifre\"}";
        for (int i = 0; i < 8; i++) assertThat(call("sinirli.derli.test", null, "POST", "/api/auth/login", bad).getStatus()).isEqualTo(401);
        assertThat(call("sinirli.derli.test", null, "POST", "/api/auth/login", "{\"username\":\"sinir\",\"password\":\"deneme-1234\"}").getStatus()).isEqualTo(429);
        assertThat(call("derli.test", null, "POST", "/api/auth/login", bad).getStatus()).as("ana adreste ayrı sayılır").isEqualTo(401);
    }
}
