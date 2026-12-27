package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.derli.api.Outbound;
import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Dışarıya açık API, MCP sunucusu, "soruyla sor" kutusu ve otomasyonun adrese haber vermesi. Yapay zekâ hizmeti taklit sunucudur. */
@TestPropertySource(properties = {"derli.ai.base-url=http://localhost:18733", "derli.ai.key=test-anahtari", "derli.ai.daily=3", "derli.webhook.allow-local=true"})
class OpenApiTests extends Api {
    static HttpServer fake;
    static final List<String> aiRequests = new CopyOnWriteArrayList<>(), hooks = new CopyOnWriteArrayList<>(), hookSigns = new CopyOnWriteArrayList<>();
    static volatile String wanted = "";

    @BeforeAll
    static void start() throws Exception {
        fake = HttpServer.create(new InetSocketAddress("localhost", 18733), 0);
        // Taklit yapay zekâ: ilk istekte müşteri aramasını ister, araç sonucu gelince sonucu cevabına koyar
        fake.createContext("/v1/messages", x -> {
            String body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            aiRequests.add(body);
            String out = body.contains("\"tool_result\"")
                    ? "{\"id\":\"msg_2\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"claude-opus-5-6\",\"content\":[{\"type\":\"text\",\"text\":\"Bulunan: " + (body.contains(wanted) ? wanted : "yok") + "\"}],\"stop_reason\":\"end_turn\",\"stop_sequence\":null,\"usage\":{\"input_tokens\":20,\"output_tokens\":8}}"
                    : "{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"claude-opus-5-6\",\"content\":[{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"musteri_ara\",\"input\":{\"q\":\"" + wanted + "\"}}],\"stop_reason\":\"tool_use\",\"stop_sequence\":null,\"usage\":{\"input_tokens\":10,\"output_tokens\":5}}";
            byte[] bytes = out.getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().add("Content-Type", "application/json");
            x.sendResponseHeaders(200, bytes.length);
            x.getResponseBody().write(bytes);
            x.close();
        });
        fake.createContext("/kanca", x -> {
            hooks.add(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            hookSigns.add(String.valueOf(x.getRequestHeaders().getFirst("X-Derlip-Imza")));
            x.sendResponseHeaders(204, -1);
            x.close();
        });
        fake.start();
    }

    @AfterAll
    static void stop() {
        fake.stop(0);
    }

    /** Anahtarla istek: oturum ve sahte istek belirteci yoktur. */
    MockHttpServletResponse key(MockHttpServletRequestBuilder req, String token, String json) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return mvc.perform(req).andReturn().getResponse();
    }

    String newKey(String role, boolean writes, String extra) throws Exception {
        return JsonPath.read(ok(post("/api/keys"), "{\"name\":\"Deneme " + n + "\",\"roleId\":" + TestRoles.id(jdbc, role) + ",\"canWrite\":" + writes + extra + "}"), "$.token");
    }

    String rpc(String token, String method, String params) throws Exception {
        MockHttpServletResponse r = key(post("/api/mcp"), token, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + params + "}");
        assertThat(r.getStatus()).isEqualTo(200);
        return r.getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void anahtarRoluKadarGorurVeYalnizOkuyanYazamaz() throws Exception {
        long c = customer("Anahtar Müşterisi");
        // Satış temsilcisi: müşteriyi görür ve düzenler, hesap hareketlerini görmez
        String reader = newKey("Satış temsilcisi", false, "");
        assertThat(reader).matches("dk_[A-Za-z0-9]{40}");

        // Anahtarsız, yanlış anahtarla ve tarayıcı oturumuyla girilmez
        assertThat(key(get("/api/v1/customers"), null, null).getStatus()).isEqualTo(401);
        assertThat(key(get("/api/v1/customers"), "dk_" + "x".repeat(40), null).getStatus()).isEqualTo(401);
        assertThat(send(get("/api/v1/customers"), null).getStatus()).isEqualTo(401);

        MockHttpServletResponse list = key(get("/api/v1/customers").param("q", "Anahtar Müşterisi " + n), reader, null);
        assertThat(list.getStatus()).as(list.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        assertThat(num(list.getContentAsString(StandardCharsets.UTF_8), "$.rows[0].id")).isEqualTo(c);
        assertThat(key(get("/api/v1/customers/" + c), reader, null).getStatus()).isEqualTo(200);

        // Rolün izni olmayan veri ve listede olmayan adres
        assertThat(key(get("/api/v1/customers/" + c + "/ledger"), reader, null).getStatus()).isEqualTo(403);
        assertThat(key(get("/api/v1/users"), reader, null).getStatus()).isEqualTo(404);
        assertThat(key(get("/api/v1/customers/1%2F..%2F..%2Fusers"), reader, null).getStatus()).isIn(400, 404);
        // Anahtar programın kendi uçlarında geçmez
        assertThat(key(get("/api/customers/" + c), reader, null).getStatus()).isEqualTo(401);

        // Yalnızca okuyan anahtar kayıt açamaz; yazabilen açar ve kayıt bağlantının adıyla geçmişe düşer
        String body = "{\"title\":\"API ile açılan " + n + "\",\"paymentDays\":30,\"active\":true}";
        assertThat(key(post("/api/v1/customers"), reader, body).getStatus()).isEqualTo(403);
        String writer = newKey("Satış temsilcisi", true, "");
        MockHttpServletResponse made = key(post("/api/v1/customers"), writer, body);
        assertThat(made.getStatus()).as(made.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        // Rolün yetkisi olmayan iş yazabilen anahtarla da yapılamaz (tahsilat)
        assertThat(key(post("/api/v1/customers/" + c + "/payments"), writer, "{\"amount\":10,\"methodId\":1,\"date\":\"" + today + "\"}").getStatus()).isEqualTo(403);

        // Anahtar hiçbir listede dönmez; bağlantı kullanıcısı kullanıcı listesinde görünmez ve şifreyle giremez
        String keys = ok(get("/api/keys"), null);
        assertThat(keys).doesNotContain(reader).doesNotContain(writer.substring(8));
        assertThat(ok(get("/api/users"), null)).doesNotContain("Bağlantı: Deneme");
        assertThat(jdbc.sql("select count(*) from api_key where token_hash = :t").param("t", reader).query(Long.class).single()).isZero();

        // Yönetici rolüne anahtar verilmez
        long admin = jdbc.sql("select id from access_role where kind = 'ADMIN' limit 1").query(Long.class).single();
        assertThat(send(post("/api/keys"), "{\"name\":\"x\",\"roleId\":" + admin + ",\"canWrite\":false}").getStatus()).isEqualTo(422);

        // Süresi dolan ve silinen anahtar geçmez
        jdbc.sql("update api_key set expires_on = current_date - 1 where token_hash = :h").param("h", com.derli.api.KeyAuth.hash(writer)).update();
        assertThat(key(get("/api/v1/customers"), writer, null).getStatus()).isEqualTo(401);
        ok(delete("/api/keys/" + jdbc.sql("select id from api_key where token_hash = :h").param("h", com.derli.api.KeyAuth.hash(reader)).query(Long.class).single()), null);
        assertThat(key(get("/api/v1/customers"), reader, null).getStatus()).isEqualTo(401);
    }

    @Test
    void mcpAraclariRoleGoreCalisir() throws Exception {
        long c = customer("MCP Müşterisi");
        String reader = newKey("Satış temsilcisi", false, "");
        assertThat(key(post("/api/mcp"), null, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}").getStatus()).isEqualTo(401);

        String init = rpc(reader, "initialize", "{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{},\"clientInfo\":{\"name\":\"test\",\"version\":\"1\"}}");
        assertThat(JsonPath.<String>read(init, "$.result.protocolVersion")).isEqualTo("2025-06-18");
        assertThat(JsonPath.<String>read(init, "$.result.serverInfo.name")).isEqualTo("derlip");
        // Bildirim cevapsızdır
        assertThat(key(post("/api/mcp"), reader, "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}").getStatus()).isEqualTo(202);

        List<String> names = JsonPath.read(rpc(reader, "tools/list", "{}"), "$.result.tools[*].name");
        assertThat(names).contains("musteri_ara", "satislar").doesNotContain("musteri_ac", "teklif_ac", "servis_kayitlari");

        String found = rpc(reader, "tools/call", "{\"name\":\"musteri_ara\",\"arguments\":{\"q\":\"MCP Müşterisi " + n + "\"}}");
        assertThat(JsonPath.<Boolean>read(found, "$.result.isError")).isFalse();
        assertThat(JsonPath.<String>read(found, "$.result.content[0].text")).contains("MCP Müşterisi " + n).contains("\"id\":" + c);

        // Yetkisi olmayan veri ve yazan araç hata döner; adres uydurulamaz
        assertThat(JsonPath.<Boolean>read(rpc(reader, "tools/call", "{\"name\":\"musteri_hesap_hareketleri\",\"arguments\":{\"id\":" + c + "}}"), "$.result.isError")).isTrue();
        assertThat(JsonPath.<Boolean>read(rpc(reader, "tools/call", "{\"name\":\"musteri_ac\",\"arguments\":{\"unvan\":\"Olmamalı\"}}"), "$.result.isError")).isTrue();
        assertThat(JsonPath.<Boolean>read(rpc(reader, "tools/call", "{\"name\":\"musteri_getir\",\"arguments\":{\"id\":\"1/../../users\"}}"), "$.result.isError")).isTrue();

        // Rapor aracı
        String sources = rpc(reader, "tools/call", "{\"name\":\"rapor_kaynaklari\",\"arguments\":{}}");
        assertThat(JsonPath.<String>read(sources, "$.result.content[0].text")).contains("satis");

        // Yazabilen anahtar teklif taslağı açar; stok düşmez, fatura kesilmez
        String writer = newKey("Satış temsilcisi", true, "");
        assertThat(JsonPath.<List<String>>read(rpc(writer, "tools/list", "{}"), "$.result.tools[*].name")).contains("teklif_ac", "musteri_ac");
        String quote = rpc(writer, "tools/call", "{\"name\":\"teklif_ac\",\"arguments\":{\"musteriId\":" + c + ",\"kalemler\":[{\"aciklama\":\"Bakım\",\"miktar\":1,\"birimFiyat\":500,\"kdv\":20}]}}");
        assertThat(JsonPath.<Boolean>read(quote, "$.result.isError")).as(quote).isFalse();
        assertThat(jdbc.sql("select count(*) from sale_order where customer_id = :c and no like 'TKL%'").param("c", c).query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("select count(*) from invoice where customer_id = :c").param("c", c).query(Long.class).single()).isZero();

        // Adresin içinde anahtar: yalnızca izin verilen okuyan anahtarda
        String ping = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";
        assertThat(key(post("/api/mcp/k/" + reader), null, ping).getStatus()).isEqualTo(401);
        String inUrl = newKey("Satış temsilcisi", false, ",\"urlOk\":true");
        assertThat(key(post("/api/mcp/k/" + inUrl), null, ping).getStatus()).isEqualTo(200);
        assertThat(send(post("/api/keys"), "{\"name\":\"x\",\"roleId\":" + TestRoles.id(jdbc, "Satış temsilcisi") + ",\"canWrite\":true,\"urlOk\":true}").getStatus()).isEqualTo(422);
    }

    @Test
    void soruylaSorAraclaCevaplarVeKapaliykenCalismaz() throws Exception {
        customer("Asistan Müşterisi");
        wanted = "Asistan Müşterisi " + n;
        // Kapalıyken soru sorulamaz, hizmete istek gitmez
        int before = aiRequests.size();
        assertThat(send(post("/api/assistant/ask"), "{\"question\":\"Kim var?\"}").getStatus()).isEqualTo(422);
        assertThat(aiRequests).hasSize(before);

        ok(put("/api/assistant/config"), "{\"enabled\":true}");
        assertThat(JsonPath.<Boolean>read(ok(get("/api/assistant"), null), "$.ready")).isTrue();
        String answer = ok(post("/api/assistant/ask"), "{\"question\":\"" + wanted + " kayıtlı mı?\"}");
        assertThat(JsonPath.<String>read(answer, "$.answer")).isEqualTo("Bulunan: " + wanted);
        assertThat(JsonPath.<List<String>>read(answer, "$.steps")).containsExactly("Müşteri ara");
        // İkinci istekte aracın sonucu gitmiş; yazan araçlar modele hiç verilmemiş
        assertThat(aiRequests.get(aiRequests.size() - 1)).contains("tool_result").contains(wanted);
        assertThat(aiRequests.get(aiRequests.size() - 2)).contains("musteri_ara").doesNotContain("musteri_ac").doesNotContain("teklif_ac");
        assertThat(jdbc.sql("select count(*) from assistant_log where question like :q").param("q", wanted + "%").query(Long.class).single()).isEqualTo(1);

        // Kurulumun anahtarıyla günlük sınır (testte 3)
        jdbc.sql("insert into assistant_log (user_id, question) select id, 'dolgu' from app_user where username = 'admin' union all select id, 'dolgu' from app_user where username = 'admin'").update();
        assertThat(send(post("/api/assistant/ask"), "{\"question\":\"Bir daha\"}").getStatus()).isEqualTo(429);
        // Firmanın kendi anahtarı sınırı kaldırır; anahtar hiçbir cevapta dönmez
        String status = ok(put("/api/assistant/config"), "{\"enabled\":true,\"apiKey\":\"firma-gizli-anahtar\"}");
        assertThat(status).doesNotContain("firma-gizli-anahtar");
        assertThat(JsonPath.<Boolean>read(status, "$.ownKey")).isTrue();
        ok(post("/api/assistant/ask"), "{\"question\":\"Bir daha\"}");
        ok(put("/api/assistant/config"), "{\"enabled\":false,\"apiKey\":\"\"}");
        jdbc.sql("delete from assistant_log").update();
    }

    @Test
    void otomasyonAdreseImzaliHaberVerir() throws Exception {
        long c = customer("Kanca Müşterisi");
        String rule = ok(post("/api/automation/rules"), "{\"name\":\"Fatura kesilince haber ver " + n + "\",\"triggerKey\":\"fatura.kesildi\",\"days\":0,\"action\":\"WEBHOOK\",\"url\":\"http://localhost:18733/kanca\",\"message\":\"{belge} kesildi\",\"repeatDays\":0,\"active\":true}");
        String secret = JsonPath.read(rule, "$.secret");
        assertThat(secret).hasSize(48);
        int before = hooks.size();
        invoice(c, 1000);
        assertThat(hooks).hasSize(before + 1);
        String body = hooks.get(hooks.size() - 1);
        assertThat(body).contains("\"olay\":\"fatura.kesildi\"").contains("Kanca Müşterisi " + n);
        assertThat(hookSigns.get(hookSigns.size() - 1)).isEqualTo(Outbound.sign(secret, body));
        ok(delete("/api/automation/rules/" + num(rule, "$.id")), null);

        // Gerçek kurulumda iç ağ adresine ve şifresiz adrese haber gönderilemez
        Outbound strict = new Outbound(false);
        for (String url : List.of("http://example.com/x", "https://127.0.0.1/x", "https://localhost/x", "https://10.0.0.5/x", "https://192.168.1.1/x", "https://169.254.169.254/latest", "https://[::1]/x", "https://kullanici:sifre@example.com/x", "https://example.com:8443/x"))
            assertThatThrownBy(() -> strict.check(url)).as(url).isInstanceOf(com.derli.common.ApiException.class);
    }
}
