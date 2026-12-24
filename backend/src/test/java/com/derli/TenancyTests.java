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
@SpringBootTest(properties = {"derli.admin-password=test-sifre-1", "derli.tenancy.enabled=true", "derli.tenancy.domain=derli.test", "derli.tenancy.signup-code=davet", "derli.paid-modules=servis"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class TenancyTests {
    @Autowired MockMvc mvc;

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
}
