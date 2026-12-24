package com.derli.work;

import static com.derli.work.JiraImport.list;
import static com.derli.work.JiraImport.map;
import static com.derli.work.JiraImport.text;

import com.derli.common.ApiException;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Jira modülü: Derli'nin kendi projelerinden ayrıdır, doğrudan Jira üzerinde çalışır. Buradaki hiçbir şey Derli'ye kayıt yazmaz;
 * yalnızca "Derli'ye aktar" istenirse JiraImport çalışır ve proje ondan sonra Derli'de sürer.
 * Bağlantı bir kez kaydedilir; API anahtarı AES-GCM ile şifrelenir, şifre anahtarı veritabanında değil dosya deposundadır.
 */
@RestController
@RequestMapping("/api/jira")
public class JiraLive {
    private static final String KEY_PATTERN = "[A-Za-z][A-Za-z0-9_]*-[0-9]+";
    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final JiraImport importer;
    private final Path filesDir;

    @Value("${derli.jira.client-id}") private String clientId;
    @Value("${derli.jira.client-secret}") private String clientSecret;
    @Value("${derli.jira.auth-url}") private String authUrl;
    @Value("${derli.jira.api-url}") private String apiUrl;
    @Value("${derli.base-url}") private String baseUrl;

    JiraLive(JdbcClient jdbc, CurrentUser currentUser, JiraImport importer, @Value("${derli.files-dir}") String dir) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.importer = importer;
        this.filesDir = Path.of(dir);
    }

    /** token hiç geri dönmez; connected bağlantının kayıtlı olduğunu söyler. */
    /** mode: OAUTH ya da TOKEN. oauthReady: kurulumda OAuth uygulaması tanımlı, "Jira ile bağlan" çalışır. */
    public record Settings(boolean connected, String mode, boolean oauthReady, String site, String email, String rootType, String completionField, String completionFormat, String startField) {}
    public record SettingsInput(@Size(max = 200) String site, @Size(max = 200) String email, @Size(max = 500) String token, @Size(max = 80) String rootType,
                                @Size(max = 60) String completionField, @Pattern(regexp = "FRACTION|PERCENT") String completionFormat, @Size(max = 60) String startField) {}
    public record Issue(String key, String title, String type, String status, String category, String assignee, String priority, LocalDate due, String updated, int progress, String parentKey) {}
    public record Board(String key, String title, String status, String description, String site, boolean imported, List<Issue> issues) {}
    public record Option(String id, String name) {}
    public record IssueDetail(Issue issue, String description, List<Option> transitions, List<Option> people, List<Comment> comments, List<String> types) {}
    public record Comment(String author, String at, String body) {}
    public record TransitionInput(@NotBlank String id) {}
    public record AssignInput(String accountId) {}
    public record CommentInput(@NotBlank @Size(max = 5000) String body) {}
    public record CreateInput(@NotBlank @Size(max = 250) String title, @NotBlank @Size(max = 80) String type) {}
    private record Saved(String site, String email, byte[] tokenEnc, String rootType, String completionField, String completionFormat, String startField, String mode, String cloudId, byte[] accessEnc, byte[] refreshEnc, java.time.Instant accessExpires) {}

    // ---- Bağlantı

    @GetMapping("/settings")
    Settings settings() {
        boolean ready = !clientId.isBlank() && !clientSecret.isBlank();
        return saved().map(s -> new Settings(true, s.mode(), ready, s.site(), s.email(), s.rootType(), s.completionField(), s.completionFormat(), s.startField())).orElse(new Settings(false, null, ready, "", "", null, null, "FRACTION", null));
    }

    /** Yalnızca yönetici. Anahtar boş gelirse kayıtlı olan kalır. Kaydetmeden önce Jira'ya bağlanıp denenir. */
    @PutMapping("/settings")
    JiraImport.Discover save(@Valid @RequestBody SettingsInput in) {
        if (currentUser.get().getRole() != AppUser.Role.ADMIN) throw ApiException.forbidden();
        var old = saved();
        boolean newToken = in.token() != null && !in.token().isBlank();
        if (!newToken && old.isPresent()) {
            // Bağlantı aynı kalır, yalnızca eşleme seçimleri değişir
            jdbc.sql("update jira_settings set root_type = :r, completion_field = :c, completion_format = :f, start_field = :st where id = 1").param("r", blank(in.rootType()), Types.VARCHAR).param("c", blank(in.completionField()), Types.VARCHAR)
                    .param("f", in.completionFormat() == null ? "FRACTION" : in.completionFormat()).param("st", blank(in.startField()), Types.VARCHAR).update();
            return importer.discover(connection());
        }
        if (!newToken || blank(in.site()) == null || blank(in.email()) == null) throw ApiException.rule("Jira adresi, e-posta ve API anahtarı gerekli");
        String token = in.token().trim();
        JiraImport.Discover found = importer.discover(new JiraImport.Connection(in.site(), in.email(), token));
        jdbc.sql("""
                insert into jira_settings (id, site, email, token_enc, root_type, completion_field, completion_format, start_field, mode) values (1, :s, :e, :t, :r, :c, :f, :st, 'TOKEN')
                on conflict (id) do update set site = excluded.site, email = excluded.email, token_enc = excluded.token_enc, root_type = excluded.root_type, mode = 'TOKEN',
                  completion_field = excluded.completion_field, completion_format = excluded.completion_format, start_field = excluded.start_field, cloud_id = null, access_enc = null, refresh_enc = null
                """).param("s", in.site().trim()).param("e", in.email().trim()).param("t", encrypt(token)).param("r", blank(in.rootType()), Types.VARCHAR).param("c", blank(in.completionField()), Types.VARCHAR)
                .param("f", in.completionFormat() == null ? "FRACTION" : in.completionFormat()).param("st", blank(in.startField()), Types.VARCHAR).update();
        return found;
    }

    // ---- OAuth 2.0 (3LO): Atlassian'ın standart yolu. Şifre ya da anahtar bu programa hiç yazılmaz, kullanıcı Atlassian'da onay verir.

    private static final String SCOPES = "read:jira-work write:jira-work read:jira-user offline_access";

    private String redirectUri() {
        return baseUrl.replaceAll("/+$", "") + "/api/jira/oauth/callback";
    }

    @GetMapping("/oauth/start")
    org.springframework.http.ResponseEntity<Void> start(jakarta.servlet.http.HttpSession session) {
        if (currentUser.get().getRole() != AppUser.Role.ADMIN) throw ApiException.forbidden();
        if (clientId.isBlank() || clientSecret.isBlank()) throw ApiException.rule("Bu kurulumda Jira OAuth uygulaması tanımlı değil");
        String state = java.util.UUID.randomUUID().toString();
        session.setAttribute("jira.oauth.state", state);
        String url = org.springframework.web.util.UriComponentsBuilder.fromUriString(authUrl + "/authorize").queryParam("audience", "api.atlassian.com").queryParam("client_id", clientId)
                .queryParam("scope", SCOPES).queryParam("redirect_uri", redirectUri()).queryParam("state", state).queryParam("response_type", "code").queryParam("prompt", "consent").build().encode().toUriString();
        return org.springframework.http.ResponseEntity.status(302).location(java.net.URI.create(url)).build();
    }

    /** Atlassian onaydan sonra buraya döner. state oturumdakiyle aynı değilse istek başkasınındır, kabul edilmez. */
    @GetMapping("/oauth/callback")
    @SuppressWarnings("unchecked")
    org.springframework.http.ResponseEntity<Void> callback(@org.springframework.web.bind.annotation.RequestParam(required = false) String code, @org.springframework.web.bind.annotation.RequestParam(required = false) String state,
                                                          jakarta.servlet.http.HttpSession session) {
        if (currentUser.get().getRole() != AppUser.Role.ADMIN) throw ApiException.forbidden();
        Object expected = session.getAttribute("jira.oauth.state");
        session.removeAttribute("jira.oauth.state");
        if (code == null || expected == null || !expected.equals(state)) return back("red");
        try {
            Map<String, Object> token = tokenCall(Map.of("grant_type", "authorization_code", "client_id", clientId, "client_secret", clientSecret, "code", code, "redirect_uri", redirectUri()));
            String access = String.valueOf(token.get("access_token"));
            List<Map<String, Object>> sites = RestClient.create().get().uri(apiUrl + "/oauth/token/accessible-resources").header("Authorization", "Bearer " + access).retrieve().body(List.class);
            if (sites == null || sites.isEmpty() || token.get("refresh_token") == null) return back("site");
            Map<String, Object> site = sites.get(0);
            jdbc.sql("""
                    insert into jira_settings (id, site, mode, cloud_id, access_enc, refresh_enc, access_expires) values (1, :s, 'OAUTH', :c, :a, :r, :x)
                    on conflict (id) do update set site = excluded.site, mode = 'OAUTH', cloud_id = excluded.cloud_id, access_enc = excluded.access_enc, refresh_enc = excluded.refresh_enc,
                      access_expires = excluded.access_expires, email = null, token_enc = null
                    """).param("s", String.valueOf(site.get("url"))).param("c", String.valueOf(site.get("id"))).param("a", encrypt(access)).param("r", encrypt(String.valueOf(token.get("refresh_token"))))
                    .param("x", java.sql.Timestamp.from(expires(token))).update();
            return back("tamam");
        } catch (RestClientException e) {
            return back("red");
        }
    }

    private static org.springframework.http.ResponseEntity<Void> back(String result) {
        return org.springframework.http.ResponseEntity.status(302).location(java.net.URI.create("/jira/ayarlar?oauth=" + result)).build();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> tokenCall(Map<String, Object> body) {
        Map<String, Object> m = RestClient.create().post().uri(authUrl + "/oauth/token").contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(Map.class);
        if (m == null || m.get("access_token") == null) throw new org.springframework.web.client.RestClientException("anahtar gelmedi");
        return m;
    }

    private static java.time.Instant expires(Map<String, Object> token) {
        return java.time.Instant.now().plusSeconds(token.get("expires_in") instanceof Number n ? n.longValue() : 3600);
    }

    /** Erişim anahtarı yaklaşık bir saat geçerlidir; süresi dolmak üzereyse yenileme anahtarıyla yenisi alınır. Atlassian yenileme anahtarını da değiştirir, o da saklanır. */
    private synchronized String access(Saved s) {
        if (s.accessExpires() != null && s.accessExpires().isAfter(java.time.Instant.now().plusSeconds(60))) return decrypt(s.accessEnc());
        try {
            Map<String, Object> token = tokenCall(Map.of("grant_type", "refresh_token", "client_id", clientId, "client_secret", clientSecret, "refresh_token", decrypt(s.refreshEnc())));
            String access = String.valueOf(token.get("access_token"));
            jdbc.sql("update jira_settings set access_enc = :a, refresh_enc = coalesce(:r, refresh_enc), access_expires = :x where id = 1").param("a", encrypt(access))
                    .param("r", token.get("refresh_token") == null ? null : encrypt(String.valueOf(token.get("refresh_token"))), Types.BINARY).param("x", java.sql.Timestamp.from(expires(token))).update();
            return access;
        } catch (RestClientException e) {
            throw ApiException.rule("Jira oturumu yenilenemedi. Jira, Bağlantı ekranından yeniden bağlanın");
        }
    }

    /** Ayar ekranındaki seçim listeleri: Jira'daki iş tipleri ve alanlar. */
    @GetMapping("/options")
    JiraImport.Discover options() {
        return importer.discover(connection());
    }

    // ---- Jira üzerinde çalışma

    @GetMapping("/live")
    JiraImport.Preview roots() {
        return importer.preview(connection(), need().rootType());
    }

    @GetMapping("/live/{key}")
    Board board(@PathVariable String key) {
        Saved s = need();
        RestClient http = JiraImport.client(connection());
        boolean whole = !key.contains("-");
        check(key, whole);
        List<String> fields = new ArrayList<>(List.of("summary", "status", "issuetype", "assignee", "priority", "duedate", "updated", "parent"));
        if (s.completionField() != null) fields.add(s.completionField());
        List<Map<String, Object>> raw = new ArrayList<>();
        String title, status = "Jira projesi", description = null;
        if (whole) {
            raw.addAll(JiraImport.search(http, "project = \"" + key + "\" ORDER BY created ASC", fields, 5000, false));
            title = key;
        } else {
            Map<String, Object> root = JiraImport.issue(http, key);
            title = text(root, "fields", "summary");
            status = text(root, "fields", "status", "name");
            description = JiraImport.plain(map(root, "fields").get("description"));
            List<String> level = List.of(key);
            while (!level.isEmpty() && raw.size() < 5000) {
                List<Map<String, Object>> found = JiraImport.search(http, "parent in (" + level.stream().map(k -> "\"" + k + "\"").collect(Collectors.joining(",")) + ") ORDER BY created ASC", fields, 5000, false);
                raw.addAll(found);
                level = found.stream().map(i -> text(i, "key")).toList();
            }
        }
        boolean imported = jdbc.sql("select count(*) from project where jira_key = :k").param("k", key).query(Long.class).single() > 0;
        return new Board(key, title, status, description, site(s), imported, raw.stream().map(i -> issue(i, s)).toList());
    }

    @GetMapping("/issue/{key}")
    IssueDetail issue(@PathVariable String key) {
        check(key, false);
        Saved s = need();
        RestClient http = JiraImport.client(connection());
        Map<String, Object> raw = JiraImport.issue(http, key);
        List<Option> transitions = list(get(http, "/rest/api/3/issue/{key}/transitions", key), "transitions").stream().map(t -> new Option(text(t, "id"), text(t, "name"))).toList();
        List<Option> people = new ArrayList<>();
        for (Map<String, Object> u : getList(http, "/rest/api/3/user/assignable/search?maxResults=200&issueKey={key}", key)) people.add(new Option(text(u, "accountId"), text(u, "displayName")));
        List<Comment> comments = list(map(map(raw, "fields"), "comment"), "comments").stream().map(c -> new Comment(text(c, "author", "displayName"), text(c, "created"), JiraImport.plain(c.get("body")))).toList();
        List<String> types = list(get(http, "/rest/api/3/project/{key}", key.substring(0, key.indexOf('-'))), "issueTypes").stream().filter(t -> !Boolean.TRUE.equals(t.get("subtask"))).map(t -> text(t, "name")).toList();
        return new IssueDetail(issue(raw, s), JiraImport.plain(map(raw, "fields").get("description")), transitions, people, comments, types);
    }

    @PostMapping("/issue/{key}/transition")
    void transition(@PathVariable String key, @Valid @RequestBody TransitionInput in) {
        check(key, false);
        send(http -> http.post().uri("/rest/api/3/issue/{key}/transitions", key).contentType(MediaType.APPLICATION_JSON).body(Map.of("transition", Map.of("id", in.id()))).retrieve().toBodilessEntity());
    }

    @PutMapping("/issue/{key}/assignee")
    void assign(@PathVariable String key, @RequestBody AssignInput in) {
        check(key, false);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("accountId", in.accountId() == null || in.accountId().isBlank() ? null : in.accountId());
        send(http -> http.put().uri("/rest/api/3/issue/{key}/assignee", key).contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toBodilessEntity());
    }

    @PostMapping("/issue/{key}/comment")
    void comment(@PathVariable String key, @Valid @RequestBody CommentInput in) {
        check(key, false);
        Map<String, Object> doc = Map.of("type", "doc", "version", 1, "content", List.of(Map.of("type", "paragraph", "content", List.of(Map.of("type", "text", "text", in.body().trim())))));
        send(http -> http.post().uri("/rest/api/3/issue/{key}/comment", key).contentType(MediaType.APPLICATION_JSON).body(Map.of("body", doc)).retrieve().toBodilessEntity());
    }

    /** Bir işin altına yeni iş açar; proje, üst işin Jira projesidir. */
    @PostMapping("/issue/{key}/children")
    Map<String, Object> create(@PathVariable String key, @Valid @RequestBody CreateInput in) {
        check(key, false);
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("project", Map.of("key", key.substring(0, key.indexOf('-'))));
        fields.put("parent", Map.of("key", key));
        fields.put("summary", in.title().trim());
        fields.put("issuetype", Map.of("name", in.type()));
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> made = JiraImport.client(connection()).post().uri("/rest/api/3/issue").contentType(MediaType.APPLICATION_JSON).body(Map.of("fields", fields)).retrieve().body(Map.class);
            return Map.of("key", made == null ? "" : String.valueOf(made.get("key")));
        } catch (RestClientException e) {
            throw refused(e);
        }
    }

    /** Projeyi Derli'ye taşır (ya da daha önce taşındıysa günceller); sonrası Derli'nin kendi proje ekranındadır. */
    @PostMapping("/live/{key}/import")
    JiraImport.Result toDerli(@PathVariable String key) {
        check(key, !key.contains("-"));
        Saved s = need();
        AppUser me = currentUser.get();
        return importer.run(connection(), key.toUpperCase(java.util.Locale.ROOT), new JiraImport.Options(s.completionField(), s.completionFormat(), s.startField()), me.getId(), me.getFullName());
    }

    // ---- Yardımcılar

    private Issue issue(Map<String, Object> i, Saved s) {
        Map<String, Object> f = map(i, "fields");
        String category = text(f, "status", "statusCategory", "key");
        String cat = "done".equals(category) ? "DONE" : "indeterminate".equals(category) ? "DOING" : "TODO";
        String updated = text(f, "updated");
        return new Issue(text(i, "key"), text(f, "summary"), text(f, "issuetype", "name"), text(f, "status", "name"), cat, text(f, "assignee", "displayName"), text(f, "priority", "name"),
                JiraImport.date(f.get("duedate")), updated == null || updated.length() < 10 ? null : updated.substring(0, 10),
                cat.equals("DONE") ? 100 : JiraImport.progress(s.completionField() == null ? null : f.get(s.completionField()), s.completionFormat()), text(f, "parent", "key"));
    }

    private static void check(String key, boolean project) {
        if (!key.matches(project ? "[A-Za-z][A-Za-z0-9_]*" : KEY_PATTERN)) throw ApiException.rule("Jira anahtarı geçersiz");
    }

    private interface Call {
        void run(RestClient http);
    }

    private void send(Call call) {
        try {
            call.run(JiraImport.client(connection()));
        } catch (RestClientException e) {
            throw refused(e);
        }
    }

    /** Jira'nın reddettiği yazma: çoğunlukla yetki ya da iş akışı kuralıdır, Jira'nın kendi açıklaması gösterilir. */
    private static ApiException refused(RestClientException e) {
        if (e instanceof org.springframework.web.client.RestClientResponseException r && r.getStatusCode().value() == 400) {
            String body = r.getResponseBodyAsString(StandardCharsets.UTF_8);
            return ApiException.rule("Jira kabul etmedi" + (body.isBlank() ? "" : ": " + (body.length() > 300 ? body.substring(0, 300) : body)));
        }
        return JiraImport.failure(e);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> get(RestClient http, String uri, String var) {
        try {
            Map<String, Object> m = http.get().uri(uri, var).retrieve().body(Map.class);
            return m == null ? Map.of() : m;
        } catch (RestClientException e) {
            throw JiraImport.failure(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> getList(RestClient http, String uri, String var) {
        try {
            List<Map<String, Object>> l = http.get().uri(uri, var).retrieve().body(List.class);
            return l == null ? List.of() : l;
        } catch (RestClientException e) {
            throw JiraImport.failure(e);
        }
    }

    private java.util.Optional<Saved> saved() {
        return jdbc.sql("select site, email, token_enc, root_type, completion_field, completion_format, start_field, mode, cloud_id, access_enc, refresh_enc, access_expires from jira_settings where id = 1")
                .query((rs, n) -> new Saved(rs.getString(1), rs.getString(2), rs.getBytes(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getBytes(10), rs.getBytes(11),
                        rs.getTimestamp(12) == null ? null : rs.getTimestamp(12).toInstant())).optional();
    }

    private Saved need() {
        return saved().orElseThrow(() -> ApiException.rule("Jira bağlantısı kurulmamış. Jira, Bağlantı ekranından kurun"));
    }

    private JiraImport.Connection connection() {
        Saved s = need();
        if ("OAUTH".equals(s.mode())) return new JiraImport.Connection(apiUrl.replaceAll("/+$", "") + "/ex/jira/" + s.cloudId(), null, access(s));
        return new JiraImport.Connection(s.site(), s.email(), decrypt(s.tokenEnc()));
    }

    private static String site(Saved s) {
        String site = s.site().trim().replaceAll("/+$", "");
        return site.contains("://") ? site : "https://" + site;
    }

    private static String blank(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    private synchronized SecretKeySpec key() {
        try {
            Path keyFile = com.derli.tenant.Tenants.files(filesDir).resolve(".jira-anahtar");
            if (!Files.exists(keyFile)) {
                Files.createDirectories(keyFile.getParent());
                byte[] fresh = new byte[32];
                new SecureRandom().nextBytes(fresh);
                Files.write(keyFile, fresh);
            }
            return new SecretKeySpec(Files.readAllBytes(keyFile), "AES");
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Jira şifre anahtarı okunamadı", e);
        }
    }

    private byte[] encrypt(String plain) {
        try {
            byte[] iv = new byte[12];
            new SecureRandom().nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            byte[] out = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[iv.length + out.length];
            System.arraycopy(iv, 0, all, 0, iv.length);
            System.arraycopy(out, 0, all, iv.length, out.length);
            return all;
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private String decrypt(byte[] all) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 0, 12));
            return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (java.security.GeneralSecurityException e) {
            throw ApiException.rule("Kayıtlı Jira anahtarı okunamadı. Bağlantı ekranından anahtarı yeniden girin");
        }
    }
}
