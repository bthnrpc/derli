package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.UriComponentsBuilder;

/** Jira OAuth 2.0 (3LO) akışı, Atlassian'ın herkese açık belgesindeki biçimde cevap veren taklit sunucuyla. Gerçek Atlassian ile denenmedi. */
@SpringBootTest(properties = {"derli.admin-password=test-sifre-1", "derli.jira.client-id=deneme-istemci", "derli.jira.client-secret=deneme-sir", "derli.base-url=http://derli.test"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class JiraOAuthTests {
    private static final List<String> CALLS = Collections.synchronizedList(new ArrayList<>());
    private static final HttpServer SERVER;

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        SERVER.createContext("/", x -> {
            String path = x.getRequestURI().getPath(), body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            CALLS.add(x.getRequestMethod() + " " + path + " " + x.getRequestHeaders().getFirst("Authorization") + " " + body);
            String out;
            // İlk anahtar hemen eskir: bir sonraki çağrı yenileme yapmak zorunda kalır
            if (path.equals("/oauth/token")) out = body.contains("refresh_token\":\"RT1") ? "{\"access_token\":\"AT2\",\"refresh_token\":\"RT2\",\"expires_in\":3600}" : "{\"access_token\":\"AT1\",\"refresh_token\":\"RT1\",\"expires_in\":1}";
            else if (path.equals("/oauth/token/accessible-resources")) out = "[{\"id\":\"bulut-1\",\"url\":\"https://ornek.atlassian.net\",\"name\":\"ornek\"}]";
            else if (path.endsWith("/rest/api/3/project/search")) out = "{\"values\":[],\"isLast\":true}";
            else out = "[]";
            byte[] bytes = out.getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().add("Content-Type", "application/json");
            x.sendResponseHeaders(200, bytes.length);
            x.getResponseBody().write(bytes);
            x.close();
        });
        SERVER.start();
    }

    @DynamicPropertySource
    static void urls(DynamicPropertyRegistry r) {
        String url = "http://127.0.0.1:" + SERVER.getAddress().getPort();
        r.add("derli.jira.auth-url", () -> url);
        r.add("derli.jira.api-url", () -> url);
    }

    @AfterAll
    static void stop() {
        SERVER.stop(0);
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;

    @Test
    void onayAnahtarYenilemeVeBearerIleCagri() throws Exception {
        MockHttpSession session = new MockHttpSession();
        String to = mvc.perform(get("/api/jira/oauth/start").session(session).with(user("admin").roles("ADMIN"))).andReturn().getResponse().getHeader("Location");
        var q = UriComponentsBuilder.fromUriString(to).build().getQueryParams();
        assertThat(to).startsWith("http://127.0.0.1:" + SERVER.getAddress().getPort() + "/authorize?");
        assertThat(q.getFirst("client_id")).isEqualTo("deneme-istemci");
        assertThat(java.net.URLDecoder.decode(q.getFirst("redirect_uri"), StandardCharsets.UTF_8)).isEqualTo("http://derli.test/api/jira/oauth/callback");
        assertThat(java.net.URLDecoder.decode(q.getFirst("scope"), StandardCharsets.UTF_8)).contains("offline_access", "write:jira-work");
        String state = q.getFirst("state");

        // Başkasının state değeriyle gelen dönüş kabul edilmez
        MockHttpSession other = new MockHttpSession();
        mvc.perform(get("/api/jira/oauth/start").session(other).with(user("admin").roles("ADMIN")));
        assertThat(mvc.perform(get("/api/jira/oauth/callback?code=kod&state=" + state).session(other).with(user("admin").roles("ADMIN"))).andReturn().getResponse().getHeader("Location")).isEqualTo("/jira/ayarlar?oauth=red");
        assertThat(jdbc.sql("select count(*) from jira_settings").query(Long.class).single()).isZero();

        assertThat(mvc.perform(get("/api/jira/oauth/callback?code=kod&state=" + state).session(session).with(user("admin").roles("ADMIN"))).andReturn().getResponse().getHeader("Location")).isEqualTo("/jira/ayarlar?oauth=tamam");
        assertThat(CALLS).anyMatch(c -> c.startsWith("POST /oauth/token") && c.contains("authorization_code") && c.contains("deneme-sir") && c.contains("\"code\":\"kod\""));
        assertThat(jdbc.sql("select mode || '|' || cloud_id || '|' || site from jira_settings").query(String.class).single()).isEqualTo("OAUTH|bulut-1|https://ornek.atlassian.net");
        assertThat(jdbc.sql("select encode(refresh_enc, 'escape') from jira_settings").query(String.class).single()).as("anahtar şifreli durur").doesNotContain("RT1");

        String settings = mvc.perform(get("/api/jira/settings").with(user("admin").roles("ADMIN"))).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(settings).contains("\"connected\":true", "\"mode\":\"OAUTH\"", "\"oauthReady\":true").doesNotContain("AT1", "RT1");

        // Süresi dolan anahtar yenilenir, Jira çağrısı bulut kimliğiyle ve yeni anahtarla gider
        assertThat(mvc.perform(get("/api/jira/options").with(user("admin").roles("ADMIN"))).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(CALLS).anyMatch(c -> c.startsWith("POST /oauth/token") && c.contains("\"grant_type\":\"refresh_token\"") && c.contains("RT1"));
        assertThat(CALLS).anyMatch(c -> c.startsWith("GET /ex/jira/bulut-1/rest/api/3/field Bearer AT2"));
        assertThat(mvc.perform(get("/api/jira/oauth/start").with(user("ofis").roles("OFFICE"))).andReturn().getResponse().getStatus()).as("bağlantıyı yalnız yönetici kurar").isIn(401, 403);
    }
}
