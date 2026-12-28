package com.derli.google;

import com.derli.common.ApiException;
import com.derli.common.Happened;
import com.derli.common.Vault;
import com.derli.security.CurrentUser;
import com.derli.tenant.Tenants;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Google İşletme Profili: yorumlar ve cevapları, gönderiler, istatistik, işletme bilgileri ve müşteriden yorum isteme bağlantısı.
 * İki katmanı vardır. Yorum bağlantısı (review_url) Google'a bağlanmadan da çalışır: firma bağlantıyı yapıştırır, otomasyon iletilerindeki {yorum} onunla dolar.
 * Geri kalan her şey Google hesabı bağlanınca açılır; bunun için kurulumda Google'ın onayladığı bir OAuth uygulaması gerekir (DERLI_GOOGLE_CLIENT_ID, DERLI_GOOGLE_CLIENT_SECRET;
 * başvuru adımları docs/google-isletme-profili.md). Firma başına tek profil (tek şube) bağlanır; yalnız yönetici görür ve yönetir.
 * Resmî belgelerine göre yazıldı; Google onayı olmadan gerçek hesapla denenemez.
 */
@Slf4j
@RestController
public class GoogleProfile {
    private static final String SCOPE = "https://www.googleapis.com/auth/business.manage";
    /** Gösterilen istatistikler; sırası ekrandaki sıradır. */
    private static final Map<String, String> METRICS = new LinkedHashMap<>();
    static {
        METRICS.put("BUSINESS_IMPRESSIONS_MOBILE_SEARCH", "Aramada görünme (telefon)");
        METRICS.put("BUSINESS_IMPRESSIONS_DESKTOP_SEARCH", "Aramada görünme (bilgisayar)");
        METRICS.put("BUSINESS_IMPRESSIONS_MOBILE_MAPS", "Haritada görünme (telefon)");
        METRICS.put("BUSINESS_IMPRESSIONS_DESKTOP_MAPS", "Haritada görünme (bilgisayar)");
        METRICS.put("CALL_CLICKS", "Arama düğmesine basan");
        METRICS.put("BUSINESS_DIRECTION_REQUESTS", "Yol tarifi isteyen");
        METRICS.put("WEBSITE_CLICKS", "Siteye tıklayan");
    }

    public record Status(String reviewUrl, boolean ready, boolean connected, String locationTitle, String connectedBy, Instant lastSync, long reviews, long unanswered, Double average) {}
    public record ReviewUrl(@Size(max = 500) @Pattern(regexp = "|https://.+", message = "Bağlantı https:// ile başlamalı") String reviewUrl) {}
    public record Place(String account, String location, String title, String address, String reviewUrl) {}
    public record Pick(@NotBlank @Pattern(regexp = "accounts/[0-9A-Za-z_-]+") String account, @NotBlank @Pattern(regexp = "locations/[0-9A-Za-z_-]+") String location, @Size(max = 300) String title, @Size(max = 500) String reviewUrl) {}
    public record Review(Long id, String reviewer, int stars, String comment, Instant createdAt, String reply, Instant replyAt) {}
    public record Reply(@NotBlank @Size(max = 4000) String comment) {}
    public record Fetched(int added, int total, String message) {}
    public record Post(String name, String summary, String type, String state, String url, String createdAt, String button, String link) {}
    public record PostInput(@NotBlank @Size(max = 1500) String summary, @Pattern(regexp = "|BOOK|ORDER|SHOP|LEARN_MORE|SIGN_UP|CALL") String button, @Size(max = 500) String link) {}
    public record Metric(String key, String name, long value) {}
    public record Keyword(String keyword, long value, boolean below) {}
    public record Performance(LocalDate from, LocalDate to, List<Metric> metrics, List<Keyword> keywords) {}
    public record Info(String title, String phone, String website, String description, String address, String status, String mapsUrl, List<String> hours) {}
    public record InfoInput(@Size(max = 500) @Pattern(regexp = "|https?://.+", message = "Adres http:// ya da https:// ile başlamalı") String website, @Size(max = 750) String description) {}
    private record Saved(String reviewUrl, String account, String location, String locationTitle, byte[] accessEnc, byte[] refreshEnc, java.sql.Timestamp accessExpires, String connectedBy, java.sql.Timestamp lastSync) {}

    private final JdbcClient jdbc;
    private final Vault vault;
    private final Tenants tenants;
    private final CurrentUser currentUser;
    private final ObjectMapper json;
    private final ApplicationEventPublisher events;
    @Value("${derli.google.client-id:}") private String clientId;
    @Value("${derli.google.client-secret:}") private String clientSecret;
    @Value("${derli.google.auth-url:https://accounts.google.com/o/oauth2/v2/auth}") private String authUrl;
    @Value("${derli.google.token-url:https://oauth2.googleapis.com/token}") private String tokenUrl;
    /** Yalnızca testte: doluysa Google'ın dört ayrı adresi yerine bu kullanılır. */
    @Value("${derli.google.test-url:}") private String testUrl;
    @Value("${derli.base-url}") private String baseUrl;

    GoogleProfile(JdbcClient jdbc, Vault vault, Tenants tenants, CurrentUser currentUser, ObjectMapper json, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.vault = vault;
        this.tenants = tenants;
        this.currentUser = currentUser;
        this.json = json;
        this.events = events;
    }

    private Saved saved() {
        return jdbc.sql("select review_url, account, location, location_title, access_enc, refresh_enc, access_expires, connected_by, last_sync from google_profile where id = 1").query(Saved.class).single();
    }

    /** Müşteriden yorum istenen bağlantı; girilmemişse boş. Otomasyon iletilerindeki {yorum} yer tutucusu bununla dolar. */
    public String reviewUrl() {
        String u = saved().reviewUrl();
        return u == null ? "" : u;
    }

    // ---- Durum ve yorum bağlantısı

    @GetMapping("/api/google")
    Status status() {
        Saved s = saved();
        record Counts(long reviews, long unanswered, Double average) {}
        Counts c = jdbc.sql("select count(*) as reviews, count(*) filter (where reply is null) as unanswered, round(avg(nullif(stars, 0)), 1)::float8 as average from google_review").query(Counts.class).single();
        return new Status(s.reviewUrl(), !clientId.isBlank() && !clientSecret.isBlank(), s.refreshEnc() != null, s.locationTitle(), s.connectedBy(), s.lastSync() == null ? null : s.lastSync().toInstant(),
                c.reviews(), c.unanswered(), c.average());
    }

    @PutMapping("/api/google/review-url")
    Status reviewUrl(@Valid @RequestBody ReviewUrl in) {
        jdbc.sql("update google_profile set review_url = :u where id = 1").param("u", in.reviewUrl() == null || in.reviewUrl().isBlank() ? null : in.reviewUrl().trim(), java.sql.Types.VARCHAR).update();
        return status();
    }

    // ---- Google hesabını bağlama (OAuth)

    /**
     * Google'a kayıtlı tek dönüş adresi vardır; firma adresleri (alt alan adları) tek tek kaydedilemez.
     * Bu yüzden Google ana adresteki herkese açık uca döner, o da isteği state içindeki firmanın adresine aktarır; oturum denetimi ve kodun anahtara çevrilmesi firmanın adresinde yapılır.
     */
    private String main() {
        return tenants.enabled() ? "https://" + tenants.domain() : baseUrl.replaceAll("/+$", "");
    }

    private String redirectUri() {
        return main() + "/api/public/google/callback";
    }

    @GetMapping("/api/google/oauth/start")
    ResponseEntity<Void> start(HttpSession session) {
        if (clientId.isBlank() || clientSecret.isBlank()) throw ApiException.rule("Bu kurulumda Google bağlantısı henüz hazır değil");
        String slug = Tenants.current(), state = (slug == null ? "-" : slug) + "." + java.util.UUID.randomUUID();
        session.setAttribute("google.oauth.state", state);
        String url = UriComponentsBuilder.fromUriString(authUrl).queryParam("client_id", clientId).queryParam("redirect_uri", redirectUri()).queryParam("response_type", "code").queryParam("scope", SCOPE)
                .queryParam("access_type", "offline").queryParam("prompt", "consent").queryParam("state", state).build().encode().toUriString();
        return ResponseEntity.status(302).location(URI.create(url)).build();
    }

    /** Herkese açık: yalnızca yönlendirir, hiçbir şey kaydetmez. Firma adı yalnızca harf, rakam ve tire olabilir; hedef her zaman kurulumun kendi alan adıdır. */
    @GetMapping("/api/public/google/callback")
    ResponseEntity<Void> callback(@RequestParam(required = false) String code, @RequestParam(required = false) String state) {
        String slug = state == null || !state.contains(".") ? "-" : state.substring(0, state.indexOf('.'));
        String host = tenants.enabled() && slug.matches("[a-z][a-z0-9-]{2,39}") ? "https://" + slug + "." + tenants.domain() : main();
        String to = UriComponentsBuilder.fromUriString(host + "/api/google/oauth/finish").queryParam("code", code == null ? "" : code).queryParam("state", state == null ? "" : state).build().encode().toUriString();
        return ResponseEntity.status(302).location(URI.create(to)).build();
    }

    /** state oturumdakiyle aynı değilse istek başkasınındır, kabul edilmez. */
    @GetMapping("/api/google/oauth/finish")
    ResponseEntity<Void> finish(@RequestParam(required = false) String code, @RequestParam(required = false) String state, HttpSession session) {
        Object expected = session.getAttribute("google.oauth.state");
        session.removeAttribute("google.oauth.state");
        String result = "red";
        if (code != null && !code.isBlank() && expected != null && expected.equals(state)) {
            try {
                JsonNode t = token(Map.of("grant_type", "authorization_code", "code", code, "redirect_uri", redirectUri()));
                if (t.path("refresh_token").asString("").isBlank()) result = "yenileme";
                else {
                    jdbc.sql("update google_profile set access_enc = :a, refresh_enc = :r, access_expires = :x, connected_by = :by, account = null, location = null, location_title = null where id = 1")
                            .param("a", vault.encrypt(t.path("access_token").asString(""))).param("r", vault.encrypt(t.path("refresh_token").asString("")))
                            .param("x", java.sql.Timestamp.from(Instant.now().plusSeconds(Math.max(60, t.path("expires_in").asLong(3600) - 60)))).param("by", currentUser.get().getFullName()).update();
                    result = "tamam";
                }
            } catch (RuntimeException e) {
                log.warn("Google bağlantısı kurulamadı: {}", e.getMessage());
            }
        }
        return ResponseEntity.status(302).location(URI.create("/ayarlar/google?oauth=" + result)).build();
    }

    @DeleteMapping("/api/google")
    Status disconnect() {
        jdbc.sql("update google_profile set access_enc = null, refresh_enc = null, access_expires = null, account = null, location = null, location_title = null, connected_by = null, last_sync = null where id = 1").update();
        jdbc.sql("delete from google_review").update();
        return status();
    }

    private JsonNode token(Map<String, String> params) {
        LinkedMultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        params.forEach(form::add);
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        String body = client().build().post().uri(tokenUrl).contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(String.class);
        return json.readTree(body == null ? "{}" : body);
    }

    private static RestClient.Builder client() {
        // Java'nın yeni istemcisi: eskisi PATCH gönderemez (işletme bilgisi güncellemesi PATCH ister)
        org.springframework.http.client.JdkClientHttpRequestFactory f = new org.springframework.http.client.JdkClientHttpRequestFactory(
                java.net.http.HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(8)).build());
        f.setReadTimeout(java.time.Duration.ofSeconds(25));
        return RestClient.builder().requestFactory(f).defaultHeader("Accept", "application/json");
    }

    /** Geçerli erişim anahtarı; süresi dolduysa yenilenir. Bağlantı yoksa ya da Google yenilemeyi reddederse anlaşılır hata döner. */
    private String access() {
        Saved s = saved();
        if (s.refreshEnc() == null) throw ApiException.rule("Google hesabı bağlı değil (Ayarlar, Google İşletme Profili)");
        if (s.accessEnc() != null && s.accessExpires() != null && s.accessExpires().toInstant().isAfter(Instant.now())) return vault.decrypt(s.accessEnc());
        try {
            JsonNode t = token(Map.of("grant_type", "refresh_token", "refresh_token", vault.decrypt(s.refreshEnc())));
            String access = t.path("access_token").asString("");
            if (access.isBlank()) throw ApiException.rule("Google bağlantısı yenilenemedi; hesabı yeniden bağlayın");
            jdbc.sql("update google_profile set access_enc = :a, access_expires = :x where id = 1").param("a", vault.encrypt(access))
                    .param("x", java.sql.Timestamp.from(Instant.now().plusSeconds(Math.max(60, t.path("expires_in").asLong(3600) - 60)))).update();
            return access;
        } catch (RestClientResponseException e) {
            throw ApiException.rule("Google bağlantısı yenilenemedi; hesabı yeniden bağlayın");
        } catch (ResourceAccessException e) {
            throw ApiException.rule("Google'a ulaşılamadı, biraz sonra yeniden deneyin");
        }
    }

    private String host(String real) {
        return testUrl.isBlank() ? real : testUrl.replaceAll("/+$", "");
    }

    private static final String ACCOUNTS = "https://mybusinessaccountmanagement.googleapis.com", INFO = "https://mybusinessbusinessinformation.googleapis.com", V4 = "https://mybusiness.googleapis.com",
            PERFORMANCE = "https://businessprofileperformance.googleapis.com";

    /** Google çağrısı: hata kodları kullanıcının anlayacağı iletiye çevrilir. method: GET, POST, PUT, PATCH, DELETE. */
    private JsonNode call(String method, String url, Object body) {
        try {
            RestClient.RequestBodySpec req = client().defaultHeader("Authorization", "Bearer " + access()).build().method(org.springframework.http.HttpMethod.valueOf(method)).uri(URI.create(url));
            String answer = (body == null ? req : req.contentType(MediaType.APPLICATION_JSON).body(body)).retrieve().body(String.class);
            return json.readTree(answer == null || answer.isBlank() ? "{}" : answer);
        } catch (RestClientResponseException e) {
            String detail = "";
            try {
                detail = json.readTree(e.getResponseBodyAsString()).path("error").path("message").asString("");
            } catch (RuntimeException ignored) { }
            throw ApiException.rule(switch (e.getStatusCode().value()) {
                case 401 -> "Google bağlantısı geçersiz olmuş; hesabı yeniden bağlayın";
                case 403 -> "Google bu işleme izin vermedi" + (detail.isBlank() ? "" : ": " + detail) + ". Profilin yöneticisi olduğunuzdan ve kurulumun Google onayının tamamlandığından emin olun.";
                case 404 -> "Google'da kayıt bulunamadı" + (detail.isBlank() ? "" : ": " + detail);
                case 429 -> "Google çok sık istek geldiğini söyledi; birkaç dakika sonra yeniden deneyin";
                default -> "Google kabul etmedi (" + e.getStatusCode().value() + ")" + (detail.isBlank() ? "" : ": " + detail);
            });
        } catch (ResourceAccessException e) {
            throw ApiException.rule("Google'a ulaşılamadı, biraz sonra yeniden deneyin");
        }
    }

    private static String q(String s) {
        return java.net.URLEncoder.encode(s, java.nio.charset.StandardCharsets.UTF_8);
    }

    // ---- Profil seçme

    /** Bağlanan hesabın yönettiği profiller (şubeler). */
    @GetMapping("/api/google/locations")
    List<Place> locations() {
        List<Place> out = new ArrayList<>();
        for (JsonNode a : call("GET", host(ACCOUNTS) + "/v1/accounts?pageSize=20", null).path("accounts")) {
            String account = a.path("name").asString("");
            if (!account.startsWith("accounts/")) continue;
            String page = "";
            for (int i = 0; i < 5; i++) {
                JsonNode r = call("GET", host(INFO) + "/v1/" + account + "/locations?readMask=" + q("name,title,storefrontAddress,metadata") + "&pageSize=100" + (page.isBlank() ? "" : "&pageToken=" + q(page)), null);
                for (JsonNode l : r.path("locations")) out.add(new Place(account, l.path("name").asString(""), l.path("title").asString(""), address(l.path("storefrontAddress")), l.path("metadata").path("newReviewUri").asString("")));
                page = r.path("nextPageToken").asString("");
                if (page.isBlank()) break;
            }
        }
        return out;
    }

    private static String address(JsonNode a) {
        List<String> parts = new ArrayList<>();
        for (JsonNode line : a.path("addressLines")) parts.add(line.asString(""));
        for (String f : List.of("locality", "administrativeArea")) if (!a.path(f).asString("").isBlank()) parts.add(a.path(f).asString(""));
        return String.join(", ", parts);
    }

    /** Yönetilecek profili seçer. Google yorum bağlantısını verdiyse ve firma kendi bağlantısını girmemişse o yazılır. */
    @PutMapping("/api/google/location")
    Status pick(@Valid @RequestBody Pick in) {
        jdbc.sql("update google_profile set account = :a, location = :l, location_title = :t, review_url = coalesce(review_url, :u) where id = 1").param("a", in.account()).param("l", in.location())
                .param("t", in.title(), java.sql.Types.VARCHAR).param("u", in.reviewUrl() != null && in.reviewUrl().startsWith("https://") ? in.reviewUrl() : null, java.sql.Types.VARCHAR).update();
        jdbc.sql("delete from google_review").update();
        return status();
    }

    private String place() {
        Saved s = saved();
        if (s.account() == null || s.location() == null) throw ApiException.rule("Önce yönetilecek profili seçin (Ayarlar, Google İşletme Profili)");
        return s.account() + "/" + s.location();
    }

    // ---- Yorumlar

    @GetMapping("/api/google/reviews")
    List<Review> reviews(@RequestParam(defaultValue = "hepsi") String f) {
        return jdbc.sql("select id, reviewer, stars, comment, created_at, reply, reply_at from google_review where (:f = 'hepsi' or (:f = 'cevapsiz' and reply is null) or (:f = 'dusuk' and stars between 1 and 3)) order by created_at desc limit 300")
                .param("f", f).query(Review.class).list();
    }

    @PostMapping("/api/google/reviews/fetch")
    Fetched fetch() {
        return pull(false);
    }

    /**
     * Yorumları Google'dan alır (en yeni 250). Elle ve kendiliğinden (otomasyon, her sabah) aynı yoldur; yorum kimliği tekildir, aynı yorum ikinci kez yeni sayılmaz,
     * değişen puan, metin ve cevap güncellenir. auto: kendiliğinden alındıysa her yeni yorum için "yorum.geldi" olayı yayınlanır.
     */
    public Fetched pull(boolean auto) {
        String place = place(), page = "";
        int added = 0, total = 0;
        for (int i = 0; i < 5; i++) {
            JsonNode r = call("GET", host(V4) + "/v4/" + place + "/reviews?pageSize=50" + (page.isBlank() ? "" : "&pageToken=" + q(page)), null);
            for (JsonNode v : r.path("reviews")) {
                String id = v.path("reviewId").asString("");
                if (id.isBlank()) continue;
                total++;
                JsonNode reply = v.path("reviewReply");
                boolean anonymous = v.path("reviewer").path("isAnonymous").asBoolean(false);
                String name = v.path("reviewer").path("displayName").asString("");
                Long fresh = jdbc.sql("""
                        insert into google_review (review_id, name, reviewer, stars, comment, created_at, reply, reply_at) values (:i, :n, :r, :s, :c, :at, :rep, :rat)
                        on conflict (review_id) do update set stars = excluded.stars, comment = excluded.comment, reply = excluded.reply, reply_at = excluded.reply_at, fetched_at = now()
                        returning case when xmax = 0 then id end
                        """).param("i", cut(id, 300)).param("n", cut(v.path("name").asString(place + "/reviews/" + id), 500)).param("r", cut(anonymous || name.isBlank() ? "Adını gizleyen kullanıcı" : name, 200)).param("s", stars(v.path("starRating").asString("")))
                        .param("c", v.path("comment").asString(""), java.sql.Types.VARCHAR).param("at", java.sql.Timestamp.from(time(v.path("createTime").asString(""))))
                        .param("rep", reply.path("comment").asString("").isBlank() ? null : reply.path("comment").asString(""), java.sql.Types.VARCHAR)
                        .param("rat", reply.path("updateTime").asString("").isBlank() ? null : java.sql.Timestamp.from(time(reply.path("updateTime").asString(""))), java.sql.Types.TIMESTAMP).query(Long.class).optional().orElse(null);
                if (fresh != null) {
                    added++;
                    if (auto) events.publishEvent(new Happened("yorum.geldi", fresh));
                }
            }
            page = r.path("nextPageToken").asString("");
            if (page.isBlank()) break;
        }
        jdbc.sql("update google_profile set last_sync = now() where id = 1").update();
        return new Fetched(added, total, added == 0 ? "Yeni yorum yok" : added + " yeni yorum alındı");
    }

    private static int stars(String rating) {
        return switch (rating) {
            case "ONE" -> 1;
            case "TWO" -> 2;
            case "THREE" -> 3;
            case "FOUR" -> 4;
            case "FIVE" -> 5;
            default -> 0;
        };
    }

    private static Instant time(String s) {
        try {
            return Instant.parse(s);
        } catch (RuntimeException e) {
            return Instant.now();
        }
    }

    /** Yoruma cevap yazar ya da var olan cevabı değiştirir; cevap herkese açık görünür. */
    @PostMapping("/api/google/reviews/{id}/reply")
    Review reply(@PathVariable Long id, @Valid @RequestBody Reply in) {
        String name = jdbc.sql("select name from google_review where id = :id").param("id", id).query(String.class).optional().orElseThrow(() -> ApiException.notFound("Yorum"));
        call("PUT", host(V4) + "/v4/" + name + "/reply", Map.of("comment", in.comment().trim()));
        jdbc.sql("update google_review set reply = :r, reply_at = now() where id = :id").param("r", in.comment().trim()).param("id", id).update();
        return jdbc.sql("select id, reviewer, stars, comment, created_at, reply, reply_at from google_review where id = :id").param("id", id).query(Review.class).single();
    }

    @DeleteMapping("/api/google/reviews/{id}/reply")
    void deleteReply(@PathVariable Long id) {
        String name = jdbc.sql("select name from google_review where id = :id").param("id", id).query(String.class).optional().orElseThrow(() -> ApiException.notFound("Yorum"));
        call("DELETE", host(V4) + "/v4/" + name + "/reply", null);
        jdbc.sql("update google_review set reply = null, reply_at = null where id = :id").param("id", id).update();
    }

    // ---- Gönderiler

    @GetMapping("/api/google/posts")
    List<Post> posts() {
        List<Post> out = new ArrayList<>();
        for (JsonNode p : call("GET", host(V4) + "/v4/" + place() + "/localPosts?pageSize=50", null).path("localPosts"))
            out.add(new Post(p.path("name").asString(""), p.path("summary").asString(""), p.path("topicType").asString(""), p.path("state").asString(""), p.path("searchUrl").asString(""), p.path("createTime").asString(""),
                    p.path("callToAction").path("actionType").asString(""), p.path("callToAction").path("url").asString("")));
        return out;
    }

    /** Duyuru gönderisi (STANDARD). Düğme seçildiyse bağlantı gerekir; "Ara" düğmesinde bağlantı gönderilmez (profildeki telefon aranır). */
    @PostMapping("/api/google/posts")
    List<Post> post(@Valid @RequestBody PostInput in) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("languageCode", "tr");
        body.put("summary", in.summary().trim());
        body.put("topicType", "STANDARD");
        if (in.button() != null && !in.button().isBlank()) {
            if (in.button().equals("CALL")) body.put("callToAction", Map.of("actionType", "CALL"));
            else {
                if (in.link() == null || !in.link().startsWith("https://")) throw ApiException.rule("Düğmenin açacağı bağlantıyı yazın (https:// ile başlamalı)");
                body.put("callToAction", Map.of("actionType", in.button(), "url", in.link().trim()));
            }
        }
        call("POST", host(V4) + "/v4/" + place() + "/localPosts", body);
        return posts();
    }

    @DeleteMapping("/api/google/posts")
    List<Post> deletePost(@RequestParam String name) {
        if (!name.startsWith(place() + "/localPosts/") || !name.matches("[A-Za-z0-9/_-]+")) throw ApiException.rule("Gönderi bu profile ait değil");
        call("DELETE", host(V4) + "/v4/" + name, null);
        return posts();
    }

    // ---- İstatistik

    /** Son 30 günün toplamları ve geçen ayın arama sözleri. Google veriyi birkaç gün gecikmeyle verir. */
    @GetMapping("/api/google/performance")
    Performance performance() {
        String location = saved().location();
        if (location == null) throw ApiException.rule("Önce yönetilecek profili seçin (Ayarlar, Google İşletme Profili)");
        LocalDate to = LocalDate.now().minusDays(1), from = to.minusDays(29);
        StringBuilder url = new StringBuilder(host(PERFORMANCE) + "/v1/" + location + ":fetchMultiDailyMetricsTimeSeries?");
        METRICS.keySet().forEach(m -> url.append("dailyMetrics=").append(m).append('&'));
        url.append("dailyRange.start_date.year=").append(from.getYear()).append("&dailyRange.start_date.month=").append(from.getMonthValue()).append("&dailyRange.start_date.day=").append(from.getDayOfMonth())
                .append("&dailyRange.end_date.year=").append(to.getYear()).append("&dailyRange.end_date.month=").append(to.getMonthValue()).append("&dailyRange.end_date.day=").append(to.getDayOfMonth());
        Map<String, Long> sums = new LinkedHashMap<>();
        for (JsonNode multi : call("GET", url.toString(), null).path("multiDailyMetricTimeSeries"))
            for (JsonNode series : multi.path("dailyMetricTimeSeries")) {
                long sum = 0;
                for (JsonNode d : series.path("timeSeries").path("datedValues")) sum += number(d.path("value"));
                sums.merge(series.path("dailyMetric").asString(""), sum, Long::sum);
            }
        List<Metric> metrics = METRICS.entrySet().stream().map(e -> new Metric(e.getKey(), e.getValue(), sums.getOrDefault(e.getKey(), 0L))).toList();
        List<Keyword> keywords = new ArrayList<>();
        LocalDate month = LocalDate.now().minusMonths(1);
        try {
            for (JsonNode k : call("GET", host(PERFORMANCE) + "/v1/" + location + "/searchkeywords/impressions/monthly?monthlyRange.start_month.year=" + month.getYear() + "&monthlyRange.start_month.month=" + month.getMonthValue()
                    + "&monthlyRange.end_month.year=" + month.getYear() + "&monthlyRange.end_month.month=" + month.getMonthValue() + "&pageSize=100", null).path("searchKeywordsCounts")) {
                JsonNode v = k.path("insightsValue");
                boolean below = v.path("value").isMissingNode();
                keywords.add(new Keyword(k.path("searchKeyword").asString(""), number(below ? v.path("threshold") : v.path("value")), below));
            }
        } catch (ApiException e) {
            log.info("Google arama sözleri okunamadı: {}", e.getMessage()); // sayılar yine gösterilir
        }
        keywords.sort((a, b) -> Long.compare(b.value(), a.value()));
        return new Performance(from, to, metrics, keywords.stream().limit(20).toList());
    }

    private static long number(JsonNode n) {
        try {
            return n.isMissingNode() || n.isNull() ? 0 : n.isNumber() ? n.asLong() : Long.parseLong(n.asString("0").trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ---- İşletme bilgileri

    private static final List<String> DAYS = List.of("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY");
    private static final List<String> DAY_NAMES = List.of("Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi", "Pazar");

    @GetMapping("/api/google/info")
    Info info() {
        String location = saved().location();
        if (location == null) throw ApiException.rule("Önce yönetilecek profili seçin (Ayarlar, Google İşletme Profili)");
        JsonNode l = call("GET", host(INFO) + "/v1/" + location + "?readMask=" + q("title,phoneNumbers,websiteUri,profile,storefrontAddress,openInfo,regularHours,metadata"), null);
        Map<String, List<String>> byDay = new LinkedHashMap<>();
        for (JsonNode p : l.path("regularHours").path("periods"))
            byDay.computeIfAbsent(p.path("openDay").asString(""), k -> new ArrayList<>()).add(clock(p.path("openTime")) + "-" + clock(p.path("closeTime")));
        List<String> hours = new ArrayList<>();
        if (!byDay.isEmpty()) for (int i = 0; i < DAYS.size(); i++) hours.add(DAY_NAMES.get(i) + ": " + (byDay.containsKey(DAYS.get(i)) ? String.join(", ", byDay.get(DAYS.get(i))) : "Kapalı"));
        String status = switch (l.path("openInfo").path("status").asString("")) {
            case "OPEN" -> "Açık";
            case "CLOSED_TEMPORARILY" -> "Geçici olarak kapalı";
            case "CLOSED_PERMANENTLY" -> "Kalıcı olarak kapalı";
            default -> "";
        };
        return new Info(l.path("title").asString(""), l.path("phoneNumbers").path("primaryPhone").asString(""), l.path("websiteUri").asString(""), l.path("profile").path("description").asString(""),
                address(l.path("storefrontAddress")), status, l.path("metadata").path("mapsUri").asString(""), hours);
    }

    private static String clock(JsonNode t) {
        return "%02d:%02d".formatted(t.path("hours").asInt(0), t.path("minutes").asInt(0));
    }

    /** İnternet sitesi ve işletme açıklaması Derlip'ten güncellenir; telefon, adres ve çalışma saatleri Google'ın kendi ekranından değiştirilir (yanlış değişiklik profili askıya aldırabilir). */
    @PutMapping("/api/google/info")
    Info update(@Valid @RequestBody InfoInput in) {
        String location = saved().location();
        if (location == null) throw ApiException.rule("Önce yönetilecek profili seçin (Ayarlar, Google İşletme Profili)");
        Map<String, Object> body = new LinkedHashMap<>();
        List<String> mask = new ArrayList<>();
        if (in.website() != null) {
            body.put("websiteUri", in.website().trim());
            mask.add("websiteUri");
        }
        if (in.description() != null) {
            body.put("profile", Map.of("description", in.description().trim()));
            mask.add("profile.description");
        }
        if (!mask.isEmpty()) call("PATCH", host(INFO) + "/v1/" + location + "?updateMask=" + q(String.join(",", mask)), body);
        return info();
    }

    private static String cut(String s, int max) {
        return s == null ? "" : s.length() <= max ? s : s.substring(0, max);
    }
}
