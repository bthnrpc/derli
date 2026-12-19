package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/** Jira aktarımı, Jira'nın herkese açık REST v3 belgesindeki biçimde cevap veren taklit sunucuyla. Gerçek Jira ile denenmedi. */
@SpringBootTest(properties = {"derli.admin-password=test-sifre-1"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class JiraTests {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    private HttpServer server;
    private final List<String> auth = Collections.synchronizedList(new ArrayList<>());
    private final List<String> calls = Collections.synchronizedList(new ArrayList<>());

    private static String issue(String key, String title, String type, String status, String category, String parent, String extra) {
        return "{\"key\":\"" + key + "\",\"fields\":{\"summary\":\"" + title + "\",\"issuetype\":{\"name\":\"" + type + "\"},\"status\":{\"name\":\"" + status + "\",\"statusCategory\":{\"key\":\"" + category + "\"}},"
                + "\"priority\":{\"name\":\"High\"},\"created\":\"2026-03-02T10:15:30.000+0300\",\"labels\":[\"cephe\"]" + (parent == null ? "" : ",\"parent\":{\"key\":\"" + parent + "\"}") + extra + "}}";
    }

    @BeforeEach
    void start() throws Exception {
        String root = issue("DEMO-1", "Örnek Bina Projesi", "Workstream", "In Progress", "indeterminate", null, ",\"duedate\":\"2026-09-30\",\"customfield_30\":\"2026-02-01\",\"customfield_13\":{\"value\":\"Kuzey\"},\"description\":{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\",\"content\":[{\"type\":\"text\",\"text\":\"Avan proje\"}]}]}");
        String a = issue("DEMO-2", "Üç boyutlu model", "Mimari", "In Progress", "indeterminate", "DEMO-1", ",\"assignee\":{\"displayName\":\"Yönetici\"},\"customfield_10\":{\"value\":\"3D Model\"},\"customfield_20\":0.5,\"customfield_99\":{\"value\":\"alan tanımı yok\"},"
                + "\"attachment\":[{\"id\":\"77\",\"filename\":\"plan.pdf\",\"mimeType\":\"application/pdf\",\"size\":5}],\"issuelinks\":[{\"type\":{\"name\":\"Blocks\"},\"outwardIssue\":{\"key\":\"DEMO-3\"}}]")
                .replaceFirst("\\{", "{\"changelog\":{\"histories\":[{\"created\":\"2026-03-05T10:00:00.000+0300\",\"author\":{\"displayName\":\"Biri\"},\"items\":[{\"field\":\"status\",\"fromString\":\"To Do\",\"toString\":\"In Progress\"}]}]},");
        String b = issue("DEMO-3", "Zemin etüdü", "Dış Hizmetler", "Done", "done", "DEMO-1", ",\"assignee\":{\"displayName\":\"Tanınmayan Kişi\"},\"resolutiondate\":\"2026-04-01T09:00:00.000+0300\",\"customfield_11\":{\"value\":\"Zemin\"},"
                + "\"comment\":{\"comments\":[{\"id\":\"900\",\"author\":{\"displayName\":\"Tanınmayan Kişi\"},\"created\":\"2026-03-20T08:00:00.000+0300\",\"body\":{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\",\"content\":[{\"type\":\"text\",\"text\":\"Rapor geldi\"}]}]}}]}");
        String c = issue("DEMO-4", "Cephe görünüşü", "Mimari", "To Do", "new", "DEMO-2", ",\"customfield_10\":{\"value\":\"Görünüş\"},\"customfield_12\":[{\"value\":\"A\"},{\"value\":\"B\"}]");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", x -> {
            auth.add(String.valueOf(x.getRequestHeaders().getFirst("Authorization")));
            String path = x.getRequestURI().getPath(), body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            calls.add(x.getRequestMethod() + " " + path + " " + body);
            String out;
            if (path.equals("/rest/api/3/field")) out = "[{\"id\":\"customfield_10\",\"name\":\"Mimari iş\",\"custom\":true,\"schema\":{\"type\":\"option\"}},{\"id\":\"customfield_11\",\"name\":\"Hizmet\",\"custom\":true,\"schema\":{\"type\":\"option\"}},"
                    + "{\"id\":\"customfield_20\",\"name\":\"Tamamlanma\",\"custom\":true,\"schema\":{\"type\":\"number\"}},{\"id\":\"customfield_30\",\"name\":\"Başlangıç\",\"custom\":true,\"schema\":{\"type\":\"date\"}},{\"id\":\"summary\",\"name\":\"Summary\",\"custom\":false,\"schema\":{\"type\":\"string\"}},"
                    + "{\"id\":\"customfield_12\",\"name\":\"Paftalar\",\"custom\":true,\"schema\":{\"type\":\"array\"}},{\"id\":\"customfield_13\",\"name\":\"Bölge\",\"custom\":true,\"schema\":{\"type\":\"option\"}}]";
            else if (path.equals("/rest/api/3/issuetype")) out = "[{\"name\":\"Workstream\",\"subtask\":false},{\"name\":\"Mimari\",\"subtask\":false},{\"name\":\"Alt iş\",\"subtask\":true}]";
            else if (path.equals("/rest/api/3/project/search")) out = "{\"values\":[{\"key\":\"DEMO\",\"name\":\"Demo Projeler\"}],\"isLast\":true}";
            else if (path.equals("/rest/api/3/project/DEMO")) out = "{\"key\":\"DEMO\",\"name\":\"Demo Projeler\",\"description\":\"Hepsi\",\"issueTypes\":[{\"name\":\"Mimari\",\"subtask\":false},{\"name\":\"Alt iş\",\"subtask\":true}]}";
            else if (path.equals("/rest/api/3/attachment/content/77")) out = "MERHA";
            else if (path.equals("/rest/api/3/search/jql") && body.contains("project = ")) out = "{\"issues\":[" + root + "," + a + "," + b + "," + c + "],\"isLast\":true}";
            else if (path.equals("/rest/api/3/issue/DEMO-1")) out = root;
            else if (path.equals("/rest/api/3/issue/DEMO-2")) out = a;
            else if (path.endsWith("/transitions")) out = "{\"transitions\":[{\"id\":\"31\",\"name\":\"Bitir\"}]}";
            else if (path.equals("/rest/api/3/user/assignable/search")) out = "[{\"accountId\":\"u1\",\"displayName\":\"Yönetici\"}]";
            else if (path.equals("/rest/api/3/issue") && x.getRequestMethod().equals("POST")) out = "{\"key\":\"DEMO-9\"}";
            else if (path.equals("/rest/api/3/search/jql") && body.contains("issuetype = ")) out = "{\"issues\":[" + root + "],\"isLast\":true}";
            // İlk sayfa bir iş ve devam anahtarı döner: sayfalama da sınanır
            else if (path.equals("/rest/api/3/search/jql") && body.contains("\\\"DEMO-1\\\"")) out = body.contains("nextPageToken") ? "{\"issues\":[" + b + "],\"isLast\":true}" : "{\"issues\":[" + a + "],\"nextPageToken\":\"s2\",\"isLast\":false}";
            else if (path.equals("/rest/api/3/search/jql") && body.contains("\\\"DEMO-2\\\"")) out = "{\"issues\":[" + c + "],\"isLast\":true}";
            else out = "{\"issues\":[],\"isLast\":true}";
            byte[] bytes = out.getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().add("Content-Type", "application/json");
            x.sendResponseHeaders(200, bytes.length);
            x.getResponseBody().write(bytes);
            x.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String send(String path, String rest) throws Exception {
        String json = "{\"site\":\"http://127.0.0.1:" + server.getAddress().getPort() + "\",\"email\":\"biri@ornek.test\",\"token\":\"gizli\"," + rest + "}";
        var r = mvc.perform(post(path).with(user("admin").roles("ADMIN")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json)).andReturn().getResponse();
        String body = r.getContentAsString(StandardCharsets.UTF_8);
        assertThat(r.getStatus()).as(body).isEqualTo(200);
        return body;
    }

    private String call(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req, String json) throws Exception {
        req.with(user("admin").roles("ADMIN")).with(csrf());
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        var r = mvc.perform(req).andReturn().getResponse();
        String body = r.getContentAsString(StandardCharsets.UTF_8);
        assertThat(r.getStatus()).as(body).isEqualTo(200);
        return body;
    }

    /** Jira modülü: bağlantı kaydedilir, Jira üzerinde çalışılır, Derli'ye kayıt yazılmaz. */
    @Test
    void jiraModuluDogrudanJiraUzerindeCalisir() throws Exception {
        String site = "http://127.0.0.1:" + server.getAddress().getPort();
        call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/jira/settings"),
                "{\"site\":\"" + site + "\",\"email\":\"biri@ornek.test\",\"token\":\"gizli\",\"rootType\":\"Workstream\",\"completionField\":\"customfield_20\",\"completionFormat\":\"FRACTION\"}");
        String settings = call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/jira/settings"), null);
        assertThat(settings).contains("\"connected\":true").doesNotContain("gizli");
        assertThat(jdbc.sql("select encode(token_enc, 'escape') from jira_settings").query(String.class).single()).as("anahtar şifreli durur").doesNotContain("gizli");

        assertThat(JsonPath.<List<String>>read(call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/jira/live"), null), "$.roots[*].key")).containsExactly("DEMO-1");
        long before = jdbc.sql("select count(*) from task").query(Long.class).single();
        String board = call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/jira/live/DEMO-1"), null);
        assertThat(JsonPath.<List<String>>read(board, "$.issues[*].key")).containsExactly("DEMO-2", "DEMO-3", "DEMO-4");
        assertThat(JsonPath.<List<Integer>>read(board, "$.issues[*].progress")).containsExactly(50, 100, 0);
        assertThat(jdbc.sql("select count(*) from task").query(Long.class).single()).as("Jira ekranı Derli'ye iş yazmaz").isEqualTo(before);

        String detail = call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/jira/issue/DEMO-2"), null);
        assertThat(JsonPath.<List<String>>read(detail, "$.transitions[*].name")).containsExactly("Bitir");
        assertThat(JsonPath.<List<String>>read(detail, "$.people[*].name")).containsExactly("Yönetici");
        assertThat(JsonPath.<List<String>>read(detail, "$.types")).containsExactly("Mimari");

        call(post("/api/jira/issue/DEMO-2/transition"), "{\"id\":\"31\"}");
        call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/jira/issue/DEMO-2/assignee"), "{\"accountId\":\"u1\"}");
        call(post("/api/jira/issue/DEMO-2/comment"), "{\"body\":\"Tamamdır\"}");
        assertThat(JsonPath.<String>read(call(post("/api/jira/issue/DEMO-1/children"), "{\"title\":\"Yeni iş\",\"type\":\"Mimari\"}"), "$.key")).isEqualTo("DEMO-9");
        assertThat(calls).anyMatch(c -> c.startsWith("POST /rest/api/3/issue/DEMO-2/transitions") && c.contains("\"id\":\"31\""));
        assertThat(calls).anyMatch(c -> c.startsWith("PUT /rest/api/3/issue/DEMO-2/assignee") && c.contains("u1"));
        assertThat(calls).anyMatch(c -> c.startsWith("POST /rest/api/3/issue/DEMO-2/comment") && c.contains("Tamamdır") && c.contains("\"type\":\"doc\""));
        assertThat(calls).anyMatch(c -> c.startsWith("POST /rest/api/3/issue ") && c.contains("\"parent\":{\"key\":\"DEMO-1\"}") && c.contains("\"project\":{\"key\":\"DEMO\"}"));
    }

    @Test
    void kokIsProjeOlurIslerTurleriVeAlanlariylaGelir() throws Exception {
        // Bağlanınca iş tipleri ve alanlar Jira'dan okunur; kullanıcı ad yazmaz
        String found = send("/api/jira/discover", "\"rootType\":null");
        assertThat(JsonPath.<List<String>>read(found, "$.issueTypes")).containsExactly("Mimari", "Workstream");
        assertThat(JsonPath.<List<String>>read(found, "$.numberFields[*].name")).containsExactly("Tamamlanma");
        assertThat(JsonPath.<List<String>>read(send("/api/jira/preview", "\"rootType\":null"), "$.roots[*].key")).containsExactly("DEMO");
        String preview = send("/api/jira/preview", "\"rootType\":\"Workstream\"");
        assertThat(JsonPath.<List<String>>read(preview, "$.roots[*].key")).containsExactly("DEMO-1");
        assertThat(auth).contains("Basic " + Base64.getEncoder().encodeToString("biri@ornek.test:gizli".getBytes(StandardCharsets.UTF_8)));

        String first = send("/api/jira/import", "\"keys\":[\"DEMO-1\"],\"completionField\":\"customfield_20\",\"completionFormat\":\"FRACTION\",\"startField\":\"customfield_30\"");
        assertThat(JsonPath.<Integer>read(first, "$[0].created")).isEqualTo(3);
        assertThat(JsonPath.<List<String>>read(first, "$[0].newTypes")).contains("Mimari", "Dış Hizmetler");
        assertThat(JsonPath.<List<String>>read(first, "$[0].fields")).containsExactlyInAnyOrder("Mimari iş", "Hizmet", "Paftalar");
        assertThat(JsonPath.<Integer>read(first, "$[0].files")).isEqualTo(1);
        assertThat(JsonPath.<Integer>read(first, "$[0].links")).isEqualTo(1);
        assertThat(JsonPath.<List<String>>read(first, "$[0].unmatchedPeople")).containsExactly("Tanınmayan Kişi");
        long project = ((Number) JsonPath.read(first, "$[0].projectId")).longValue();

        assertThat(jdbc.sql("select name || '|' || key || '|' || start_on || '|' || due_on || '|' || description from project where id = :p").param("p", project).query(String.class).single())
                .isEqualTo("Örnek Bina Projesi|DEMO1|2026-02-01|2026-09-30|Avan proje");
        assertThat(jdbc.sql("""
                select t.jira_key || ':' || d.name || ':' || s.category || ':' || t.progress || ':' || t.priority || ':' || coalesce(u.username, '-') || ':' || coalesce(p.jira_key, '-')
                from task t join definition d on d.id = t.type_id join project_status s on s.id = t.status_id left join app_user u on u.id = t.assignee_id left join task p on p.id = t.parent_id
                where t.project_id = :p order by t.no
                """).param("p", project).query(String.class).list())
                .containsExactly("DEMO-2:Mimari:DOING:50:HIGH:admin:-", "DEMO-3:Dış Hizmetler:DONE:100:HIGH:-:-", "DEMO-4:Mimari:TODO:0:HIGH:-:DEMO-2");
        // Seçim alanı kendi iş türüne bağlanır ve değerleri seçenek olur
        assertThat(jdbc.sql("select f.choices::text || ' ' || (select string_agg(d.name, ',') from definition d where f.type_ids @> to_jsonb(d.id)) from custom_field f where f.entity = 'TASK' and f.name = 'Mimari iş'").query(String.class).single())
                .isEqualTo("[\"3D Model\", \"Görünüş\"] Mimari");
        assertThat(jdbc.sql("select v.value from custom_value v join custom_field f on f.id = v.field_id join task t on t.id = v.entity_id where f.name = 'Hizmet' and t.jira_key = 'DEMO-3'").query(String.class).single()).isEqualTo("Zemin");
        assertThat(jdbc.sql("select v.value from custom_value v join custom_field f on f.id = v.field_id where f.entity = 'PROJECT' and f.name = 'Bölge' and v.entity_id = :p").param("p", project).query(String.class).single()).isEqualTo("Kuzey");
        assertThat(jdbc.sql("select f.kind || ':' || v.value from custom_value v join custom_field f on f.id = v.field_id join task t on t.id = v.entity_id where f.name = 'Paftalar' and t.project_id = :p").param("p", project).query(String.class).single()).isEqualTo("TEXT:A, B");
        assertThat(jdbc.sql("select a.name || ':' || a.size from attachment a join task t on t.id = a.entity_id where a.entity = 'TASK' and t.project_id = :p").param("p", project).query(String.class).single()).isEqualTo("plan.pdf:5");
        assertThat(jdbc.sql("select l.kind || ':' || a.jira_key || '>' || b.jira_key from task_link l join task a on a.id = l.from_id join task b on b.id = l.to_id where a.project_id = :p").param("p", project).query(String.class).single()).isEqualTo("BLOCKS:DEMO-2>DEMO-3");
        assertThat(jdbc.sql("select e.by_user || ':' || e.message from task_event e join task t on t.id = e.task_id where t.project_id = :p and e.message like 'Durum:%'").param("p", project).query(String.class).single()).isEqualTo("Biri:Durum: To Do → In Progress");
        assertThat(jdbc.sql("select body from comment where jira_id = :j").param("j", project + ":DEMO-3:900").query(String.class).single()).isEqualTo("Jira, Tanınmayan Kişi, 2026-03-20:\nRapor geldi");
        assertThat(jdbc.sql("select count(*) from project_status where project_id = :p").param("p", project).query(Long.class).single()).isEqualTo(3);

        // Yeniden aktarım kayıt çoğaltmaz
        String again = send("/api/jira/import", "\"keys\":[\"DEMO-1\"],\"completionField\":\"customfield_20\",\"completionFormat\":\"FRACTION\"");
        assertThat(JsonPath.<Integer>read(again, "$[0].created")).isZero();
        assertThat(JsonPath.<Integer>read(again, "$[0].updated")).isEqualTo(3);
        assertThat(JsonPath.<Integer>read(again, "$[0].comments")).isZero();
        assertThat(jdbc.sql("select count(*) from task where project_id = :p").param("p", project).query(Long.class).single()).isEqualTo(3);
        assertThat(JsonPath.<Integer>read(again, "$[0].files")).isZero();
        assertThat(JsonPath.<Boolean>read(send("/api/jira/preview", "\"rootType\":\"Workstream\""), "$.roots[0].imported")).isTrue();

        // Jira projesinin tamamı tek proje: kök iş de bir iş olur, altındakiler onun alt işi
        String whole = send("/api/jira/import", "\"keys\":[\"DEMO\"]");
        assertThat(JsonPath.<Integer>read(whole, "$[0].created")).isEqualTo(4);
        long all = ((Number) JsonPath.read(whole, "$[0].projectId")).longValue();
        assertThat(jdbc.sql("select p.name || '|' || p.description from project p where id = :p").param("p", all).query(String.class).single()).isEqualTo("Demo Projeler|Hepsi");
        assertThat(jdbc.sql("select t.jira_key || '<' || coalesce(u.jira_key, '-') from task t left join task u on u.id = t.parent_id where t.project_id = :p order by t.no").param("p", all).query(String.class).list())
                .containsExactly("DEMO-1<-", "DEMO-2<DEMO-1", "DEMO-3<DEMO-1", "DEMO-4<DEMO-2");
    }
}
