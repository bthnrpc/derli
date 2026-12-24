package com.derli.work;

import com.derli.common.ApiException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Jira Cloud'dan proje aktarımı (REST API v3, e-posta + API anahtarı).
 * Jira'daki kurgu: bir "kök" iş tipi (örneğin Workstream) projedir, altındaki işler ve onların alt işleri görevdir.
 * Karşılıklar: kök iş = proje, iş tipi = iş türü, durum = projenin durumu (kategorisiyle), tek seçimli özel alan = o iş türüne bağlı
 * seçim alanı, tamamlanma alanı = ilerleme yüzdesi, yorum = yorum. Bağlantı bilgisi saklanmaz, her istekte gelir.
 * Aynı kök yeniden aktarılırsa kayıtlar jira_key ile bulunur ve güncellenir.
 */
@Component
public class JiraImport {
    private static final DateTimeFormatter JIRA_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSZ");
    private static final long MAX_FILE = 25L * 1024 * 1024;
    private final JdbcClient jdbc;
    private final java.nio.file.Path dir;

    JiraImport(JdbcClient jdbc, @org.springframework.beans.factory.annotation.Value("${derli.files-dir}") String dir) {
        this.jdbc = jdbc;
        this.dir = java.nio.file.Path.of(dir);
    }

    public record Connection(String site, String email, String token) {}
    public record Root(String key, String title, String status, boolean imported) {}
    public record Field(String id, String name) {}
    public record Preview(List<Root> roots) {}
    /** Bağlanınca Jira'dan okunanlar: iş tipleri ve eşlenebilecek alanlar. Kullanıcı hiçbir adı elle yazmaz. */
    public record Discover(int projectCount, List<String> issueTypes, List<Field> numberFields, List<Field> dateFields) {}
    /** completionFormat: FRACTION (0-1) ya da PERCENT (0-100). */
    public record Options(String completionField, String completionFormat, String startField) {}
    public record Result(String key, long projectId, String projectName, int created, int updated, int comments, List<String> newTypes, List<String> fields, List<String> unmatchedPeople, int files, int links) {}

    @SuppressWarnings("unchecked")
    public Discover discover(Connection c) {
        RestClient http = client(c);
        List<Field> numbers = new ArrayList<>(), dates = new ArrayList<>();
        for (Map<String, Object> f : fields(http)) {
            String type = text(f, "schema", "type");
            if (!Boolean.TRUE.equals(f.get("custom"))) continue;
            if ("number".equals(type)) numbers.add(new Field(text(f, "id"), text(f, "name")));
            if ("date".equals(type)) dates.add(new Field(text(f, "id"), text(f, "name")));
        }
        Set<String> types = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        try {
            List<Map<String, Object>> all = http.get().uri("/rest/api/3/issuetype").retrieve().body(List.class);
            if (all != null) for (Map<String, Object> t : all) if (!Boolean.TRUE.equals(t.get("subtask")) && t.get("name") != null) types.add(String.valueOf(t.get("name")));
        } catch (RestClientException e) {
            throw failure(e);
        }
        return new Discover(projects(http).size(), List.copyOf(types), numbers, dates);
    }

    /** rootType boşsa her Jira projesi bir projedir; doluysa o iş tipindeki her iş bir projedir. */
    public Preview preview(Connection c, String rootType) {
        RestClient http = client(c);
        Set<String> known = Set.copyOf(jdbc.sql("select jira_key from project where jira_key is not null").query(String.class).list());
        List<Root> roots = new ArrayList<>();
        if (rootType == null || rootType.isBlank()) {
            for (Map<String, Object> p : projects(http)) roots.add(new Root(text(p, "key"), text(p, "name"), "Jira projesi", known.contains(text(p, "key"))));
            return new Preview(roots);
        }
        for (Map<String, Object> i : search(http, "issuetype = \"" + rootType.replace("\"", "") + "\" ORDER BY created DESC", List.of("summary", "status"), 500, false))
            roots.add(new Root(text(i, "key"), text(i, "fields", "summary"), text(i, "fields", "status", "name"), known.contains(text(i, "key"))));
        return new Preview(roots);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> projects(RestClient http) {
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            for (int at = 0; at < 2000; at += 100) {
                Map<String, Object> page = http.get().uri("/rest/api/3/project/search?maxResults=100&startAt=" + at).retrieve().body(Map.class);
                if (page == null) break;
                out.addAll(list(page, "values"));
                if (Boolean.TRUE.equals(page.get("isLast")) || list(page, "values").isEmpty()) break;
            }
        } catch (RestClientException e) {
            throw failure(e);
        }
        return out;
    }

    @Transactional
    public Result run(Connection c, String rootKey, Options o, long userId, String userName) {
        RestClient http = client(c);
        Map<String, Map<String, Object>> fieldDefs = new LinkedHashMap<>();
        for (Map<String, Object> f : fields(http)) fieldDefs.put(text(f, "id"), f);
        boolean whole = !rootKey.contains("-"); // Jira projesinin tamamı tek proje
        Map<String, Object> root;
        List<Map<String, Object>> issues = new ArrayList<>();
        if (whole) {
            Map<String, Object> p = jiraProject(http, rootKey);
            if (p.get("key") == null) throw ApiException.rule(rootKey + " Jira'da bulunamadı");
            Map<String, Object> pf = new LinkedHashMap<>();
            pf.put("summary", p.get("name"));
            pf.put("description", p.get("description"));
            root = Map.of("key", rootKey, "fields", pf);
            issues.addAll(search(http, "project = \"" + rootKey + "\" ORDER BY created ASC", List.of("*all"), 20000, true));
        } else {
            root = issue(http, rootKey);
            if (root.get("key") == null) throw ApiException.rule(rootKey + " Jira'da bulunamadı");
            // Kökün altındaki bütün işler, üst iş önce
            List<String> level = List.of(rootKey);
            while (!level.isEmpty() && issues.size() < 20000) {
                String in = level.stream().map(k -> "\"" + k + "\"").collect(Collectors.joining(","));
                List<Map<String, Object>> found = search(http, "parent in (" + in + ") ORDER BY created ASC", List.of("*all"), 20000, true);
                issues.addAll(found);
                level = found.stream().map(i -> text(i, "key")).toList();
            }
        }

        long project = project(root, rootKey, o);
        Map<String, Long> statuses = statuses(project, issues);
        List<String> newTypes = new ArrayList<>();
        Map<String, Long> types = types(issues, newTypes);
        jdbc.sql("update project set type_ids = cast(:t as jsonb) where id = :p").param("t", new TreeSet<>(types.values()).stream().map(String::valueOf).collect(Collectors.joining(",", "[", "]"))).param("p", project).update();
        jdbc.sql("insert into project_member (project_id, user_id) values (:p, :u) on conflict do nothing").param("p", project).param("u", userId).update();

        Map<String, Long> people = new LinkedHashMap<>();
        jdbc.sql("select id, lower(full_name), lower(username) from app_user where active").query((rs, n) -> { people.put(rs.getString(2), rs.getLong(1)); people.putIfAbsent(rs.getString(3), rs.getLong(1)); return 0; }).list();
        Set<String> unmatched = new TreeSet<>();
        Set<String> usedFields = new LinkedHashSet<>();
        Map<String, Long> taskIds = new LinkedHashMap<>();
        jdbc.sql("select jira_key, id from task where project_id = :p and jira_key is not null").param("p", project).query((rs, n) -> taskIds.put(rs.getString(1), rs.getLong(2))).list();
        int created = 0, updated = 0, comments = 0, files = 0, links = 0;
        // Kökün tek seçimli alanları projenin alanı olur (ofis, proje tipi gibi)
        for (var e : map(root, "fields").entrySet()) {
            String value = choice(e.getValue());
            Map<String, Object> def = fieldDefs.get(e.getKey());
            if (value == null || def == null || !e.getKey().startsWith("customfield_")) continue;
            long field = customField("PROJECT", cut(text(def, "name"), 80), "CHOICE", cut(value, 200), null);
            jdbc.sql("insert into custom_value (field_id, entity_id, value) values (:f, :e, :v) on conflict (field_id, entity_id) do update set value = excluded.value").param("f", field).param("e", project).param("v", cut(value, 200)).update();
        }

        for (Map<String, Object> i : issues) {
            String key = text(i, "key");
            Map<String, Object> f = map(i, "fields");
            String typeName = text(f, "issuetype", "name");
            boolean done = "done".equals(text(f, "status", "statusCategory", "key"));
            String person = text(f, "assignee", "displayName");
            Long assignee = person == null ? null : people.get(person.toLowerCase(Locale.ROOT));
            String mail = text(f, "assignee", "emailAddress");
            if (assignee == null && mail != null) assignee = people.get(mail.split("@")[0].toLowerCase(Locale.ROOT));
            if (person != null && assignee == null) unmatched.add(person);
            if (assignee != null) jdbc.sql("insert into project_member (project_id, user_id) values (:p, :u) on conflict do nothing").param("p", project).param("u", assignee).update();
            int progress = done ? 100 : progress(o.completionField() == null ? null : f.get(o.completionField()), o.completionFormat());
            Long parent = taskIds.get(or(text(f, "parent", "key"), "")); // sonradan gelen üst iş ikinci geçişte bağlanır
            List<?> labelList = f.get("labels") instanceof List<?> l ? l : List.of();
            String labels = cut(labelList.stream().map(String::valueOf).collect(Collectors.joining(",")), 400);
            boolean exists = taskIds.containsKey(key);
            var q = exists
                    ? jdbc.sql("""
                        update task set title = :title, description = :d, type_id = :type, priority = :pr, status_id = :st, assignee_id = :a, start_on = :s, due_on = :due, progress = :pg, labels = :l,
                               parent_id = :parent, done_at = :done, version = version + 1 where id = :id
                        """).param("id", taskIds.get(key))
                    : jdbc.sql("""
                        insert into task (project_id, no, parent_id, title, description, type_id, priority, status_id, assignee_id, reporter_id, start_on, due_on, progress, labels, sort, created_at, done_at, jira_key)
                        values (:p, :no, :parent, :title, :d, :type, :pr, :st, :a, :u, :s, :due, :pg, :l, :no, coalesce(:created, now()), :done, :key) returning id
                        """).param("p", project).param("no", nextNo(project)).param("u", userId).param("key", key).param("created", time(text(f, "created")), Types.TIMESTAMP_WITH_TIMEZONE);
            q = q.param("parent", parent, Types.BIGINT).param("title", cut(or(text(f, "summary"), key), 300)).param("d", cut(plain(f.get("description")), 20000), Types.VARCHAR)
                    .param("type", types.get(typeName)).param("pr", priority(text(f, "priority", "name"))).param("st", statuses.get(cut(text(f, "status", "name"), 60)))
                    .param("a", assignee, Types.BIGINT).param("s", o.startField() == null ? null : date(f.get(o.startField())), Types.DATE).param("due", date(f.get("duedate")), Types.DATE)
                    .param("pg", progress).param("l", labels).param("done", done ? time(or(text(f, "resolutiondate"), text(f, "updated"))) : null, Types.TIMESTAMP_WITH_TIMEZONE);
            long id;
            if (exists) {
                q.update();
                id = taskIds.get(key);
                updated++;
            } else {
                id = q.query(Long.class).single();
                taskIds.put(key, id);
                created++;
                // Jira'daki durum ve atama geçmişi iş geçmişine yazılır
                for (Map<String, Object> h : list(map(i, "changelog"), "histories"))
                    for (Map<String, Object> item : list(h, "items")) {
                        String what = text(item, "field");
                        if (!"status".equals(what) && !"assignee".equals(what)) continue;
                        jdbc.sql("insert into task_event (task_id, at, by_user, message) values (:t, coalesce(:at, now()), :by, :m)").param("t", id).param("at", time(text(h, "created")), Types.TIMESTAMP_WITH_TIMEZONE)
                                .param("by", cut(or(text(h, "author", "displayName"), "Jira"), 120))
                                .param("m", cut(("status".equals(what) ? "Durum: " : "Atanan: ") + or(text(item, "fromString"), "yok") + " → " + or(text(item, "toString"), "yok"), 500)).update();
                    }
                jdbc.sql("insert into task_event (task_id, by_user, message) values (:t, :by, :m)").param("t", id).param("by", userName)
                        .param("m", cut("Jira'dan aktarıldı (" + key + ")" + (person != null && assignee == null ? ". Jira'da atanan: " + person : ""), 500)).update();
            }
            // Seçimli özel alanlar iş türüne bağlı alan olur: tek seçim seçim alanı, çok seçim yazı alanı
            for (var e : f.entrySet()) {
                Map<String, Object> def = fieldDefs.get(e.getKey());
                if (def == null || !e.getKey().startsWith("customfield_")) continue;
                String one = choice(e.getValue()), many = e.getValue() instanceof List<?> l ? l.stream().map(JiraImport::choice).filter(java.util.Objects::nonNull).collect(Collectors.joining(", ")) : "";
                if (one == null && many.isEmpty()) continue;
                String name = cut(text(def, "name"), 80);
                long field = customField("TASK", name, one != null ? "CHOICE" : "TEXT", one == null ? null : cut(one, 200), types.get(typeName));
                usedFields.add(name);
                jdbc.sql("insert into custom_value (field_id, entity_id, value) values (:f, :e, :v) on conflict (field_id, entity_id) do update set value = excluded.value")
                        .param("f", field).param("e", id).param("v", cut(one != null ? one : many, one != null ? 200 : 2000)).update();
            }
            for (Map<String, Object> file : list(f, "attachment")) files += file(http, file, id, userId, project);
            for (Map<String, Object> cm : list(map(f, "comment"), "comments")) {
                String at = text(cm, "created");
                String body = "Jira, " + or(text(cm, "author", "displayName"), "bilinmiyor") + (at == null || at.length() < 10 ? "" : ", " + at.substring(0, 10)) + ":\n" + or(plain(cm.get("body")), "");
                comments += jdbc.sql("insert into comment (entity, entity_id, user_id, body, created_at, jira_id) values ('TASK', :e, :u, :b, coalesce(:at, now()), :j) on conflict (jira_id) do nothing")
                        .param("e", id).param("u", userId).param("b", cut(body, 10000)).param("at", time(at), Types.TIMESTAMP_WITH_TIMEZONE).param("j", project + ":" + key + ":" + text(cm, "id")).update();
            }
        }
        // İkinci geçiş: üst iş ve bağlantılar, iki ucu da aktarılmış olanlar
        for (Map<String, Object> i : issues) {
            Map<String, Object> f = map(i, "fields");
            Long self = taskIds.get(text(i, "key")), parent = taskIds.get(or(text(f, "parent", "key"), ""));
            if (self != null && parent != null && !parent.equals(self)) jdbc.sql("update task set parent_id = :p where id = :id and parent_id is distinct from :p").param("p", parent).param("id", self).update();
            for (Map<String, Object> l : list(f, "issuelinks")) {
                Long other = taskIds.get(or(text(l, "outwardIssue", "key"), ""));
                if (self == null || other == null || other.equals(self)) continue;
                String name = or(text(l, "type", "name"), "").toLowerCase(Locale.ROOT);
                links += jdbc.sql("insert into task_link (from_id, to_id, kind) values (:a, :b, :k) on conflict do nothing").param("a", self).param("b", other)
                        .param("k", name.contains("block") ? "BLOCKS" : name.contains("duplic") || name.contains("clone") ? "DUPLICATES" : "RELATES").update();
            }
        }
        return new Result(rootKey, project, jdbc.sql("select name from project where id = :p").param("p", project).query(String.class).single(), created, updated, comments, newTypes, List.copyOf(usedFields), List.copyOf(unmatched), files, links);
    }

    private long project(Map<String, Object> root, String rootKey, Options o) {
        Map<String, Object> f = map(root, "fields");
        String name = cut(or(text(f, "summary"), rootKey), 200);
        String status = "done".equals(text(f, "status", "statusCategory", "key")) ? "DONE" : "ACTIVE";
        LocalDate start = o.startField() == null ? null : date(f.get(o.startField())), due = date(f.get("duedate"));
        var existing = jdbc.sql("select id from project where jira_key = :k").param("k", rootKey).query(Long.class).optional();
        if (existing.isPresent()) {
            jdbc.sql("update project set name = :n, description = :d, status = :s, start_on = :st, due_on = :due, version = version + 1 where id = :id").param("n", name).param("d", cut(plain(f.get("description")), 4000), Types.VARCHAR)
                    .param("s", status).param("st", start, Types.DATE).param("due", due, Types.DATE).param("id", existing.get()).update();
            return existing.get();
        }
        // Proje kodu en çok 10 harf: Jira anahtarından, çakışırsa sonuna sayı eklenir
        String base = rootKey.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        if (base.isEmpty()) base = "JIRA";
        String code = cut(base, 10);
        for (int n = 2; jdbc.sql("select count(*) from project where key = :k").param("k", code).query(Long.class).single() > 0; n++) code = cut(base, 10 - String.valueOf(n).length()) + n;
        return jdbc.sql("insert into project (key, name, description, status, start_on, due_on, jira_key) values (:k, :n, :d, :s, :st, :due, :j) returning id").param("k", code).param("n", name)
                .param("d", cut(plain(f.get("description")), 4000), Types.VARCHAR).param("s", status).param("st", start, Types.DATE).param("due", due, Types.DATE).param("j", rootKey).query(Long.class).single();
    }

    /** Jira'daki durum adları projeye yazılır; bir kategoride hiç durum yoksa pano bozulmasın diye varsayılanı eklenir. */
    private Map<String, Long> statuses(long project, List<Map<String, Object>> issues) {
        Map<String, String> wanted = new LinkedHashMap<>();
        for (Map<String, Object> i : issues) {
            String cat = text(i, "fields", "status", "statusCategory", "key");
            wanted.putIfAbsent(cut(or(text(i, "fields", "status", "name"), "Yapılacak"), 60), "done".equals(cat) ? "DONE" : "indeterminate".equals(cat) ? "DOING" : "TODO");
        }
        Map<String, Long> ids = new LinkedHashMap<>();
        Map<String, String> have = new LinkedHashMap<>();
        jdbc.sql("select name, id, category from project_status where project_id = :p").param("p", project).query((rs, n) -> { ids.put(rs.getString(1), rs.getLong(2)); have.put(rs.getString(1), rs.getString(3)); return 0; }).list();
        for (String[] d : new String[][] {{"Yapılacak", "TODO"}, {"Devam ediyor", "DOING"}, {"Tamamlandı", "DONE"}})
            if (!wanted.containsValue(d[1]) && !have.containsValue(d[1])) wanted.put(d[0], d[1]);
        for (var e : wanted.entrySet()) {
            if (ids.containsKey(e.getKey())) continue;
            int sort = switch (e.getValue()) { case "TODO" -> 100; case "DOING" -> 200; default -> 300; } + ids.size();
            ids.put(e.getKey(), jdbc.sql("insert into project_status (project_id, name, category, sort) values (:p, :n, :c, :s) returning id").param("p", project).param("n", e.getKey()).param("c", e.getValue()).param("s", sort).query(Long.class).single());
        }
        return ids;
    }

    private Map<String, Long> types(List<Map<String, Object>> issues, List<String> added) {
        Map<String, Long> ids = new LinkedHashMap<>();
        for (Map<String, Object> i : issues) {
            String raw = text(i, "fields", "issuetype", "name");
            if (ids.containsKey(raw)) continue;
            String name = cut(or(raw, "Görev"), 80);
            var id = jdbc.sql("select id from definition where kind = 'TASK_TYPE' and lower(name) = lower(:n)").param("n", name).query(Long.class).optional();
            if (id.isEmpty()) added.add(name);
            ids.put(raw, id.orElseGet(() -> jdbc.sql("insert into definition (kind, name, sort) values ('TASK_TYPE', :n, (select coalesce(max(sort), 0) + 1 from definition where kind = 'TASK_TYPE')) returning id")
                    .param("n", name).query(Long.class).single()));
        }
        return ids;
    }

    /** Alan yoksa açılır; seçenek ve iş türü listesine eksik olan eklenir. */
    private long customField(String entity, String name, String kind, String value, Long typeId) {
        var id = jdbc.sql("select id from custom_field where entity = :e and name = :n").param("e", entity).param("n", name).query(Long.class).optional();
        long field = id.orElseGet(() -> jdbc.sql("insert into custom_field (entity, name, kind, sort) values (:e, :n, :k, (select coalesce(max(sort), 0) + 1 from custom_field where entity = :e)) returning id").param("e", entity).param("n", name).param("k", kind).query(Long.class).single());
        if (value != null) jdbc.sql("update custom_field set choices = choices || to_jsonb(cast(:v as text)) where id = :id and kind = 'CHOICE' and not choices @> to_jsonb(cast(:v as text))").param("v", value).param("id", field).update();
        if (typeId != null) jdbc.sql("update custom_field set type_ids = type_ids || to_jsonb(cast(:t as bigint)) where id = :id and not type_ids @> to_jsonb(cast(:t as bigint))").param("t", typeId).param("id", field).update();
        return field;
    }

    /** Jira seçim değeri: {"value": "..."}; iç içe seçimde alt değer de eklenir. */
    private static String choice(Object v) {
        if (!(v instanceof Map<?, ?> m) || !(m.get("value") instanceof String s)) return null;
        return m.get("child") instanceof Map<?, ?> c && c.get("value") instanceof String sub ? s + " / " + sub : s;
    }

    /** Eki indirip dosya deposuna koyar. İnmeyen ya da çok büyük dosya atlanır, aktarım durmaz. */
    private int file(RestClient http, Map<String, Object> file, long taskId, long userId, long project) {
        String jiraId = text(file, "id"), name = or(text(file, "filename"), "dosya"), mark = project + ":" + jiraId;
        long size = file.get("size") instanceof Number n ? n.longValue() : 0;
        if (jiraId == null || size > MAX_FILE || jdbc.sql("select count(*) from attachment where jira_id = :j").param("j", mark).query(Long.class).single() > 0) return 0;
        try {
            byte[] bytes = http.get().uri("/rest/api/3/attachment/content/{id}", jiraId).retrieve().body(byte[].class);
            if (bytes == null || bytes.length == 0 || bytes.length > MAX_FILE) return 0;
            String key = java.util.UUID.randomUUID().toString();
            java.nio.file.Files.createDirectories(com.derli.tenant.Tenants.files(dir));
            java.nio.file.Files.write(com.derli.tenant.Tenants.files(dir).resolve(key), bytes);
            String type = or(text(file, "mimeType"), "application/octet-stream");
            String clean = name.replace('\\', '/');
            clean = clean.substring(clean.lastIndexOf('/') + 1);
            jdbc.sql("insert into attachment (entity, entity_id, user_id, name, content_type, size, storage_key, created_at, jira_id) values ('TASK', :e, :u, :n, :t, :s, :k, coalesce(:at, now()), :j)").param("e", taskId).param("u", userId)
                    .param("n", cut(clean.isBlank() ? "dosya" : clean, 255)).param("t", type.length() > 120 ? "application/octet-stream" : type).param("s", (long) bytes.length).param("k", key)
                    .param("at", time(text(file, "created")), Types.TIMESTAMP_WITH_TIMEZONE).param("j", mark).update();
            return 1;
        } catch (RestClientException | java.io.IOException e) {
            return 0;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> jiraProject(RestClient http, String key) {
        try {
            Map<String, Object> m = http.get().uri("/rest/api/3/project/{key}", key).retrieve().body(Map.class);
            return m == null ? Map.of() : m;
        } catch (RestClientException e) {
            throw failure(e);
        }
    }

    private int nextNo(long project) {
        return jdbc.sql("update project set next_no = next_no + 1 where id = :p returning next_no - 1").param("p", project).query(Integer.class).single();
    }

    static int progress(Object raw, String format) {
        if (!(raw instanceof Number n)) return 0;
        double v = "PERCENT".equals(format) ? n.doubleValue() : n.doubleValue() * 100;
        return (int) Math.round(Math.max(0, Math.min(100, v)));
    }

    private static String priority(String jira) {
        if (jira == null) return "NORMAL";
        return switch (jira.toLowerCase(Locale.ROOT)) { case "highest", "blocker", "critical" -> "URGENT"; case "high", "major" -> "HIGH"; case "low", "lowest", "minor", "trivial" -> "LOW"; default -> "NORMAL"; };
    }

    // ---- Jira

    static RestClient client(Connection c) {
        String site = c.site() == null ? "" : c.site().trim().replaceAll("/+$", "");
        if (!site.contains("://")) site = "https://" + site;
        URI uri;
        try { uri = URI.create(site); } catch (IllegalArgumentException e) { throw ApiException.rule("Jira adresi geçersiz"); }
        boolean local = "localhost".equals(uri.getHost()) || "127.0.0.1".equals(uri.getHost());
        if (uri.getHost() == null || !("https".equals(uri.getScheme()) || local)) throw ApiException.rule("Jira adresi https ile başlamalı, örnek: https://firmaniz.atlassian.net");
        // E-posta yoksa OAuth erişim anahtarıdır (Bearer); varsa API anahtarıdır (Basic)
        String auth = c.email() == null ? null : Base64.getEncoder().encodeToString((c.email().trim() + ":" + c.token().trim()).getBytes(StandardCharsets.UTF_8));
        // Yanlış adreste ekran dakikalarca beklemesin
        var factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(java.time.Duration.ofSeconds(8));
        factory.setReadTimeout(java.time.Duration.ofSeconds(30));
        return RestClient.builder().requestFactory(factory).baseUrl(site).defaultHeader("Authorization", auth == null ? "Bearer " + c.token() : "Basic " + auth).defaultHeader("Accept", "application/json").build();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> issue(RestClient http, String key) {
        try {
            Map<String, Object> m = http.get().uri("/rest/api/3/issue/{key}?fields=*all", key).retrieve().body(Map.class);
            return m == null ? Map.of() : m;
        } catch (RestClientException e) {
            throw failure(e);
        }
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> fields(RestClient http) {
        try {
            List<Map<String, Object>> l = http.get().uri("/rest/api/3/field").retrieve().body(List.class);
            return l == null ? List.of() : l;
        } catch (RestClientException e) {
            throw failure(e);
        }
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> search(RestClient http, String jql, List<String> fields, int limit, boolean history) {
        List<Map<String, Object>> out = new ArrayList<>();
        String next = null;
        try {
            do {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("jql", jql);
                body.put("fields", fields);
                body.put("maxResults", 100);
                if (history) body.put("expand", "changelog");
                if (next != null) body.put("nextPageToken", next);
                Map<String, Object> page = http.post().uri("/rest/api/3/search/jql").contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(Map.class);
                if (page == null) break;
                out.addAll(list(page, "issues"));
                next = page.get("nextPageToken") instanceof String s && !Boolean.TRUE.equals(page.get("isLast")) ? s : null;
            } while (next != null && out.size() < limit);
        } catch (RestClientException e) {
            throw failure(e);
        }
        return out;
    }

    static ApiException failure(RestClientException e) {
        if (e instanceof RestClientResponseException r) {
            int s = r.getStatusCode().value();
            if (s == 401 || s == 403) return ApiException.rule("Jira girişi kabul etmedi. E-posta ve API anahtarını kontrol edin");
            if (s == 404) return ApiException.rule("Jira'da bulunamadı. Adresi ve anahtarı kontrol edin");
            return ApiException.rule("Jira hata döndü (" + s + ")");
        }
        return ApiException.rule("Jira'ya ulaşılamadı. Adresi ve internet bağlantısını kontrol edin");
    }

    // ---- Yardımcılar

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Map<String, Object> m, String key) {
        return m != null && m.get(key) instanceof Map<?, ?> x ? (Map<String, Object>) x : Map.of();
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> list(Map<String, Object> m, String key) {
        return m != null && m.get(key) instanceof List<?> x ? (List<Map<String, Object>>) x : List.of();
    }

    static String text(Map<String, Object> m, String... path) {
        Map<String, Object> at = m;
        for (int i = 0; i < path.length - 1; i++) at = map(at, path[i]);
        Object v = at == null ? null : at.get(path[path.length - 1]);
        return v == null ? null : String.valueOf(v);
    }

    private static String or(String a, String b) {
        return a == null || a.isBlank() ? b : a;
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }

    static LocalDate date(Object v) {
        try { return v instanceof String s && s.length() >= 10 ? LocalDate.parse(s.substring(0, 10)) : null; } catch (RuntimeException e) { return null; }
    }

    private static OffsetDateTime time(String s) {
        if (s == null) return null;
        try { return OffsetDateTime.parse(s, JIRA_TIME); } catch (RuntimeException e) {
            try { return OffsetDateTime.parse(s); } catch (RuntimeException e2) { return null; }
        }
    }

    /** Jira metni belge ağacı (ADF) olarak verir; düz yazıya çevrilir. */
    static String plain(Object node) {
        if (node == null) return null;
        if (node instanceof String s) return s;
        StringBuilder out = new StringBuilder();
        walk(node, out);
        String s = out.toString().replaceAll("\n{3,}", "\n\n").strip();
        return s.isEmpty() ? null : s;
    }

    private static void walk(Object node, StringBuilder out) {
        if (!(node instanceof Map<?, ?> m)) return;
        Object type = m.get("type");
        if ("text".equals(type) && m.get("text") != null) out.append(m.get("text"));
        if ("hardBreak".equals(type)) out.append('\n');
        if ("mention".equals(type) && m.get("attrs") instanceof Map<?, ?> a && a.get("text") != null) out.append(a.get("text"));
        if ("listItem".equals(type)) out.append("- ");
        if (m.get("content") instanceof List<?> l) for (Object c : l) walk(c, out);
        if (type != null && Set.of("paragraph", "heading", "listItem", "codeBlock", "blockquote", "tableRow").contains(type)) out.append('\n');
    }
}
