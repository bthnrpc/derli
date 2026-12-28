package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;

/** Google İşletme Profili: yorum bağlantısı, hesabı bağlama, yorumlar ve cevap, gönderi, istatistik, işletme bilgisi. Google taklit sunucudur. */
@TestPropertySource(properties = {"derli.google.client-id=cid", "derli.google.client-secret=csec", "derli.google.auth-url=http://localhost:18740/auth", "derli.google.token-url=http://localhost:18740/token",
        "derli.google.test-url=http://localhost:18740/api"})
class GoogleTests extends Api {
    private static void answer(HttpExchange x, String body) throws java.io.IOException {
        byte[] out = body.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().add("Content-Type", "application/json");
        x.sendResponseHeaders(200, out.length);
        x.getResponseBody().write(out);
        x.close();
    }

    @Test
    void profilBaglanirYorumCevaplanirGonderiAtilir() throws Exception {
        List<String> seen = new CopyOnWriteArrayList<>();
        HttpServer fake = HttpServer.create(new InetSocketAddress("localhost", 18740), 0);
        fake.createContext("/token", x -> {
            String body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seen.add("token " + body);
            answer(x, body.contains("grant_type=authorization_code") ? "{\"access_token\":\"erisim-1\",\"refresh_token\":\"yenile-1\",\"expires_in\":3600}" : "{\"access_token\":\"erisim-2\",\"expires_in\":3600}");
        });
        fake.createContext("/api", x -> {
            String path = x.getRequestURI().getPath(), body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seen.add(x.getRequestMethod() + " " + path + "?" + x.getRequestURI().getQuery() + " " + x.getRequestHeaders().getFirst("Authorization") + " " + body);
            if (path.equals("/api/v1/accounts")) answer(x, "{\"accounts\":[{\"name\":\"accounts/11\",\"accountName\":\"Deneme\"}]}");
            else if (path.equals("/api/v1/accounts/11/locations")) answer(x, "{\"locations\":[{\"name\":\"locations/22\",\"title\":\"Derli Deneme Şubesi\",\"storefrontAddress\":{\"addressLines\":[\"Cad. 1\"],\"locality\":\"Şişli\",\"administrativeArea\":\"İstanbul\"},"
                    + "\"metadata\":{\"newReviewUri\":\"https://g.page/r/deneme/review\",\"mapsUri\":\"https://maps.google.com/?cid=1\"}}]}");
            else if (path.equals("/api/v4/accounts/11/locations/22/reviews")) answer(x, """
                    {"reviews":[
                      {"name":"accounts/11/locations/22/reviews/r1","reviewId":"r1","reviewer":{"displayName":"Ali Veli"},"starRating":"FIVE","comment":"Çok memnun kaldım","createTime":"2026-12-20T10:00:00Z","updateTime":"2026-12-20T10:00:00Z"},
                      {"name":"accounts/11/locations/22/reviews/r2","reviewId":"r2","reviewer":{"isAnonymous":true},"starRating":"TWO","comment":"Geç geldiler","createTime":"2026-12-22T10:00:00Z","updateTime":"2026-12-22T10:00:00Z",
                       "reviewReply":{"comment":"Özür dileriz","updateTime":"2026-12-23T09:00:00Z"}}],"averageRating":3.5,"totalReviewCount":2}
                    """);
            else if (path.equals("/api/v4/accounts/11/locations/22/reviews/r1/reply")) answer(x, "{\"comment\":\"Teşekkürler\"}");
            else if (path.equals("/api/v4/accounts/11/locations/22/localPosts")) answer(x, x.getRequestMethod().equals("POST") ? "{\"name\":\"accounts/11/locations/22/localPosts/p1\"}"
                    : "{\"localPosts\":[{\"name\":\"accounts/11/locations/22/localPosts/p1\",\"summary\":\"Yılbaşı kampanyası\",\"topicType\":\"STANDARD\",\"state\":\"LIVE\",\"searchUrl\":\"https://g.co/p1\",\"createTime\":\"2026-12-28T10:00:00Z\"}]}");
            else if (path.equals("/api/v1/locations/22:fetchMultiDailyMetricsTimeSeries")) answer(x, """
                    {"multiDailyMetricTimeSeries":[{"dailyMetricTimeSeries":[
                      {"dailyMetric":"CALL_CLICKS","timeSeries":{"datedValues":[{"date":{"year":2026,"month":12,"day":1},"value":"4"},{"date":{"year":2026,"month":12,"day":2}},{"date":{"year":2026,"month":12,"day":3},"value":"6"}]}},
                      {"dailyMetric":"WEBSITE_CLICKS","timeSeries":{"datedValues":[{"date":{"year":2026,"month":12,"day":1},"value":"12"}]}}]}]}
                    """);
            else if (path.equals("/api/v1/locations/22/searchkeywords/impressions/monthly")) answer(x, "{\"searchKeywordsCounts\":[{\"searchKeyword\":\"fotokopi servisi\",\"insightsValue\":{\"value\":\"84\"}},{\"searchKeyword\":\"toner\",\"insightsValue\":{\"threshold\":\"15\"}}]}");
            else if (path.equals("/api/v1/locations/22")) answer(x, "{\"title\":\"Derli Deneme Şubesi\",\"phoneNumbers\":{\"primaryPhone\":\"0212 000 00 00\"},\"websiteUri\":\"https://ornek.test\",\"profile\":{\"description\":\"Eski açıklama\"},"
                    + "\"openInfo\":{\"status\":\"OPEN\"},\"regularHours\":{\"periods\":[{\"openDay\":\"MONDAY\",\"openTime\":{\"hours\":9},\"closeDay\":\"MONDAY\",\"closeTime\":{\"hours\":18,\"minutes\":30}}]},\"metadata\":{\"mapsUri\":\"https://maps.google.com/?cid=1\"}}");
            else {
                x.sendResponseHeaders(404, -1);
                x.close();
            }
        });
        fake.start();
        try {
            // Yalnız yönetici; yorum bağlantısı girilmeden {yorum} geçen kural kaydedilmez
            assertThat(mvc.perform(get("/api/google").with(user("ofis").roles("USER"))).andReturn().getResponse().getStatus()).isEqualTo(403);
            String rule = "{\"name\":\"Yorum iste " + n + "\",\"triggerKey\":\"servis.tamamlandi\",\"action\":\"EMAIL_CUSTOMER\",\"message\":\"Yorum: {yorum}\",\"active\":false}";
            ok(put("/api/google/review-url"), "{\"reviewUrl\":\"\"}");
            assertThat(send(post("/api/automation/rules"), rule).getStatus()).isEqualTo(422);
            assertThat(send(put("/api/google/review-url"), "{\"reviewUrl\":\"http://sifresiz.test\"}").getStatus()).isEqualTo(400);
            ok(put("/api/google/review-url"), "{\"reviewUrl\":\"https://g.page/r/elle/review\"}");
            long ruleId = num(ok(post("/api/automation/rules"), rule), "$.id");
            ok(delete("/api/automation/rules/" + ruleId), null);

            // Bağlama: Google'a gidiş, herkese açık dönüş ucu yalnızca yönlendirir, kod oturumdaki state ile doğrulanıp anahtara çevrilir
            String status = ok(get("/api/google"), null);
            assertThat(JsonPath.<Boolean>read(status, "$.ready")).isTrue();
            assertThat(JsonPath.<Boolean>read(status, "$.connected")).isFalse();
            MockHttpSession session = new MockHttpSession();
            String to = mvc.perform(get("/api/google/oauth/start").session(session).with(user("admin").roles("ADMIN"))).andReturn().getResponse().getHeader("Location");
            assertThat(to).startsWith("http://localhost:18740/auth?client_id=cid").contains("access_type=offline", "business.manage", "redirect_uri=http://localhost:8095/api/public/google/callback");
            String state = to.substring(to.indexOf("state=") + 6);
            String forward = mvc.perform(get("/api/public/google/callback?code=kod-1&state=" + state)).andReturn().getResponse().getHeader("Location");
            assertThat(forward).isEqualTo("http://localhost:8095/api/google/oauth/finish?code=kod-1&state=" + state);
            assertThat(mvc.perform(get("/api/google/oauth/finish?code=kod-1&state=baskasi").session(session).with(user("admin").roles("ADMIN"))).andReturn().getResponse().getHeader("Location")).endsWith("oauth=red");
            session = new MockHttpSession();
            to = mvc.perform(get("/api/google/oauth/start").session(session).with(user("admin").roles("ADMIN"))).andReturn().getResponse().getHeader("Location");
            state = to.substring(to.indexOf("state=") + 6);
            assertThat(mvc.perform(get("/api/google/oauth/finish?code=kod-1&state=" + state).session(session).with(user("admin").roles("ADMIN"))).andReturn().getResponse().getHeader("Location")).endsWith("oauth=tamam");
            assertThat(seen).anyMatch(x -> x.startsWith("token ") && x.contains("code=kod-1") && x.contains("client_secret=csec"));
            assertThat(new String(jdbc.sql("select refresh_enc from google_profile").query(byte[].class).single(), StandardCharsets.ISO_8859_1)).as("anahtar açık saklanmaz").doesNotContain("yenile-1");

            // Profil seçilir; elle girilmiş yorum bağlantısı Google'ınkiyle ezilmez
            assertThat(send(post("/api/google/reviews/fetch"), null).getStatus()).as("profil seçilmeden").isEqualTo(422);
            String places = ok(get("/api/google/locations"), null);
            assertThat(JsonPath.<String>read(places, "$[0].title")).isEqualTo("Derli Deneme Şubesi");
            assertThat(JsonPath.<String>read(places, "$[0].address")).isEqualTo("Cad. 1, Şişli, İstanbul");
            String picked = ok(put("/api/google/location"), "{\"account\":\"accounts/11\",\"location\":\"locations/22\",\"title\":\"Derli Deneme Şubesi\",\"reviewUrl\":\"https://g.page/r/deneme/review\"}");
            assertThat(JsonPath.<String>read(picked, "$.reviewUrl")).isEqualTo("https://g.page/r/elle/review");

            // Yorumlar: ikinci alımda yeniden sayılmaz; cevap Google'a gider
            assertThat(num(ok(post("/api/google/reviews/fetch"), null), "$.added")).isEqualTo(2);
            assertThat(num(ok(post("/api/google/reviews/fetch"), null), "$.added")).isZero();
            String reviews = ok(get("/api/google/reviews"), null);
            assertThat(JsonPath.<List<String>>read(reviews, "$[*].reviewer")).containsExactly("Adını gizleyen kullanıcı", "Ali Veli");
            assertThat(JsonPath.<List<Integer>>read(reviews, "$[*].stars")).containsExactly(2, 5);
            assertThat(JsonPath.<List<Object>>read(ok(get("/api/google/reviews?f=cevapsiz"), null), "$")).hasSize(1);
            assertThat(JsonPath.<List<Object>>read(ok(get("/api/google/reviews?f=dusuk"), null), "$")).hasSize(1);
            long first = ((Number) JsonPath.<List<Object>>read(reviews, "$[?(@.reviewer=='Ali Veli')].id").get(0)).longValue();
            assertThat(JsonPath.<String>read(ok(post("/api/google/reviews/" + first + "/reply"), "{\"comment\":\"Teşekkürler\"}"), "$.reply")).isEqualTo("Teşekkürler");
            assertThat(seen).anyMatch(x -> x.startsWith("PUT /api/v4/accounts/11/locations/22/reviews/r1/reply") && x.contains("Bearer erisim-1") && x.contains("Teşekkürler"));
            String after = ok(get("/api/google"), null);
            assertThat(num(after, "$.unanswered")).isZero();
            assertThat(dbl(after, "$.average")).isEqualTo(3.5);

            // Otomasyon: "Her sabah" kuralı aynı yoldan alır; yeni yorum bildirim kuralını çalıştırır
            long daily = num(ok(post("/api/automation/rules"), "{\"name\":\"Yorum al " + n + "\",\"triggerKey\":\"zaman.hersabah\",\"action\":\"FETCH_REVIEWS\",\"message\":\"Yorumlar alındı\",\"active\":true}"), "$.id");
            long tell = num(ok(post("/api/automation/rules"), "{\"name\":\"Yorum haber " + n + "\",\"triggerKey\":\"yorum.geldi\",\"action\":\"NOTIFY\",\"target\":\"ADMINS\",\"message\":\"{musteri}: {belge}\",\"active\":true}"), "$.id");
            jdbc.sql("delete from google_review where review_id = 'r2'").update();
            assertThat(num(ok(post("/api/automation/rules/" + daily + "/run"), null), "$.done")).isEqualTo(1);
            assertThat(JsonPath.<String>read(ok(get("/api/automation/rules/" + tell + "/log"), null), "$[0].title")).isEqualTo("2 yıldız");
            ok(delete("/api/automation/rules/" + daily), null);
            ok(delete("/api/automation/rules/" + tell), null);

            // Gönderi: düğme seçilince bağlantı zorunlu
            assertThat(send(post("/api/google/posts"), "{\"summary\":\"Yılbaşı kampanyası\",\"button\":\"LEARN_MORE\"}").getStatus()).isEqualTo(422);
            String posts = ok(post("/api/google/posts"), "{\"summary\":\"Yılbaşı kampanyası\",\"button\":\"LEARN_MORE\",\"link\":\"https://ornek.test/kampanya\"}");
            assertThat(JsonPath.<String>read(posts, "$[0].state")).isEqualTo("LIVE");
            assertThat(seen).anyMatch(x -> x.startsWith("POST /api/v4/accounts/11/locations/22/localPosts") && x.contains("\"topicType\":\"STANDARD\"") && x.contains("LEARN_MORE"));
            assertThat(send(delete("/api/google/posts?name=accounts/99/locations/1/localPosts/x"), null).getStatus()).as("başka profilin gönderisi").isEqualTo(422);

            // İstatistik: günlük değerler toplanır, boş gün sıfırdır; eşiğin altındaki söz "az" diye işaretlenir
            String perf = ok(get("/api/google/performance"), null);
            assertThat(((Number) JsonPath.<List<Object>>read(perf, "$.metrics[?(@.key=='CALL_CLICKS')].value").get(0)).intValue()).isEqualTo(10);
            assertThat(((Number) JsonPath.<List<Object>>read(perf, "$.metrics[?(@.key=='WEBSITE_CLICKS')].value").get(0)).intValue()).isEqualTo(12);
            assertThat(JsonPath.<String>read(perf, "$.keywords[0].keyword")).isEqualTo("fotokopi servisi");
            assertThat(JsonPath.<Boolean>read(perf, "$.keywords[1].below")).isTrue();
            assertThat(seen).anyMatch(x -> x.contains("fetchMultiDailyMetricsTimeSeries") && x.contains("dailyMetrics=CALL_CLICKS") && x.contains("dailyRange.start_date.year="));

            // İşletme bilgisi: saatler okunur, site ve açıklama güncellenir
            String info = ok(get("/api/google/info"), null);
            assertThat(JsonPath.<String>read(info, "$.status")).isEqualTo("Açık");
            assertThat(JsonPath.<List<String>>read(info, "$.hours")).contains("Pazartesi: 09:00-18:30", "Pazar: Kapalı");
            ok(put("/api/google/info"), "{\"website\":\"https://ornek.test\",\"description\":\"Yeni açıklama\"}");
            assertThat(seen).anyMatch(x -> x.startsWith("PATCH /api/v1/locations/22?updateMask=websiteUri,profile.description") && x.contains("Yeni açıklama"));

            // Bağlantı kaldırılınca anahtar ve alınmış yorumlar silinir, yorum bağlantısı durur
            String off = ok(delete("/api/google"), null);
            assertThat(JsonPath.<Boolean>read(off, "$.connected")).isFalse();
            assertThat(JsonPath.<String>read(off, "$.reviewUrl")).isEqualTo("https://g.page/r/elle/review");
            assertThat(num(off, "$.reviews")).isZero();
        } finally {
            fake.stop(0);
            jdbc.sql("update google_profile set review_url = null, access_enc = null, refresh_enc = null, account = null, location = null, location_title = null where id = 1").update();
            jdbc.sql("delete from google_review").update();
        }
    }
}
