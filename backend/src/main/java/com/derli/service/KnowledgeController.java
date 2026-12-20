package com.derli.service;

import com.derli.common.ApiException;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.sql.Types;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Bilgi defteri: firmanın yazılı bilgisi (arıza çözümü, kurulum, nasıl yapılır). Konular Ayarlar'dan tanımlanır; herkes okur ve yazar, silmeyi ofis yapar.
 * Arıza çözümleri yeni servis kaydında benzer çözüm olarak önerilir.
 * Çözüm yazıları servis kayıtlarına bağlanır; hangi çözümün kaç işte işe yaradığı böylece görülür.
 * Arıza grupları da Ayarlar'dan tanımlanır.
 */
@RestController
@RequestMapping("/api/kb")
@RequiredArgsConstructor
@Transactional
public class KnowledgeController {
    private static final String SELECT = """
            select a.id, a.title, a.body, a.topic_id, a.fault_group_id, a.device_model, a.tags, a.created_by, a.updated_at,
                   (select count(*) from kb_link l where l.article_id = a.id) as uses
            from kb_article a
            """;
    private final JdbcClient jdbc;
    private final TicketService tickets;
    private final CurrentUser currentUser;

    public record Article(Long id, String title, String body, Long topicId, Long faultGroupId, String deviceModel, String tags, String createdBy, Instant updatedAt, long uses) {}
    public record ArticleInput(@NotBlank @Size(max = 200) String title, @NotBlank @Size(max = 20000) String body, Long topicId, @Size(max = 400) String tags, Long ticketId) {}
    public record Linked(Long id, String no, String customerTitle, String device) {}
    public record Detail(Article article, List<Linked> tickets) {}
    /** Benzer, daha önce tamamlanmış servis kaydı ve orada yazılan çözüm. */
    public record Solved(Long id, String no, String device, String complaint, String resolution, Instant completedAt) {}
    public record Suggestions(List<Article> articles, List<Solved> tickets, List<Long> linked) {}

    @GetMapping
    @Transactional(readOnly = true)
    public List<Article> list() {
        return jdbc.sql(SELECT + " order by a.updated_at desc").query(Article.class).list();
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public Detail get(@PathVariable long id) {
        return new Detail(find(id), jdbc.sql("""
                select t.id, t.no, c.title as customer_title, coalesce(d.brand || ' ' || d.model, t.item_name) as device
                from kb_link l join ticket t on t.id = l.ticket_id join customer c on c.id = t.customer_id left join device d on d.id = t.device_id
                where l.article_id = :a order by t.id desc limit 100
                """).param("a", id).query(Linked.class).list());
    }

    /**
     * ticketId verilirse yazı o servis kaydına bağlı açılır; kaydın arıza grubu ve cihaz modeli yazıya kendiliğinden işlenir.
     * Bu ikisi formda sorulmaz: yalnızca benzer servis kaydında öneri çıkarmak için tutulur. Yazının diğer alanları türüne göre Ayarlar'dan tanımlanır.
     */
    @PostMapping
    public Map<String, Long> create(@Valid @RequestBody ArticleInput in) {
        topic(in.topicId());
        Ticket t = in.ticketId() == null ? null : tickets.find(in.ticketId());
        String model = t == null ? null : t.getDevice() != null ? t.getDevice().getBrand() + " " + t.getDevice().getModel() : t.getItemName();
        Long id = params(jdbc.sql("insert into kb_article (title, body, topic_id, fault_group_id, device_model, tags, created_by) values (:t, :b, :topic, :g, :m, :tags, :by) returning id"), in)
                .param("g", t == null ? null : t.getFaultGroupId(), Types.BIGINT).param("m", blank(model), Types.VARCHAR).param("by", currentUser.get().getFullName()).query(Long.class).single();
        if (t != null) link(id, in.ticketId());
        return Map.of("id", id);
    }

    @PutMapping("/{id}")
    public void update(@PathVariable long id, @Valid @RequestBody ArticleInput in) {
        find(id);
        topic(in.topicId());
        params(jdbc.sql("update kb_article set title = :t, body = :b, topic_id = :topic, tags = :tags, updated_at = now() where id = :id"), in).param("id", id).update();
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable long id) {
        AppUser.Role role = currentUser.get().getRole();
        if (role != AppUser.Role.ADMIN && role != AppUser.Role.OFFICE) throw ApiException.forbidden();
        find(id);
        jdbc.sql("delete from custom_value where entity_id = :id and field_id in (select id from custom_field where entity = 'ARTICLE')").param("id", id).update();
        jdbc.sql("delete from kb_article where id = :id").param("id", id).update();
    }

    /** Çözümü servis kaydına bağlar: "bu işte bu çözüm işe yaradı". */
    @PostMapping("/{id}/tickets/{ticketId}")
    public void link(@PathVariable long id, @PathVariable long ticketId) {
        Article a = find(id);
        tickets.find(ticketId);
        if (jdbc.sql("insert into kb_link (article_id, ticket_id) values (:a, :t) on conflict do nothing").param("a", id).param("t", ticketId).update() > 0)
            jdbc.sql("insert into ticket_event (ticket_id, at, by_user, message) values (:t, now(), :by, :m)").param("t", ticketId).param("by", currentUser.get().getFullName())
                    .param("m", ("Bilgi defterinden çözüm bağlandı: " + a.title()).substring(0, Math.min(500, 34 + a.title().length()))).update();
    }

    @DeleteMapping("/{id}/tickets/{ticketId}")
    public void unlink(@PathVariable long id, @PathVariable long ticketId) {
        tickets.find(ticketId);
        jdbc.sql("delete from kb_link where article_id = :a and ticket_id = :t").param("a", id).param("t", ticketId).update();
    }

    /**
     * Bir servis kaydı için öneriler. Yazı puanı: aynı arıza grubu, aynı cihaz modeli ve şikâyetteki kelimelerin yazıda geçmesi.
     * Ayrıca aynı model ya da aynı arıza grubunda daha önce tamamlanmış kayıtlar, yazılmış çözümleriyle.
     */
    @GetMapping("/suggest/{ticketId}")
    @Transactional(readOnly = true)
    public Suggestions suggest(@PathVariable long ticketId) {
        Ticket t = tickets.find(ticketId);
        String model = t.getDevice() != null ? t.getDevice().getBrand() + " " + t.getDevice().getModel() : t.getItemName() == null ? "" : t.getItemName();
        String modelKey = fold(model);
        Set<String> words = Arrays.stream(fold(t.getComplaint() == null ? "" : t.getComplaint()).split("[^\\p{L}0-9]+")).filter(w -> w.length() >= 4).collect(Collectors.toSet());
        record Scored(Article a, int score) {}
        List<Article> articles = list().stream().map(a -> {
            int score = 0;
            if (a.faultGroupId() != null && a.faultGroupId().equals(t.getFaultGroupId())) score += 3;
            String am = fold(a.deviceModel() == null ? "" : a.deviceModel());
            if (!am.isBlank() && !modelKey.isBlank() && (modelKey.contains(am) || am.contains(modelKey))) score += 3;
            String text = fold(a.title() + " " + a.tags() + " " + a.body());
            score += (int) words.stream().filter(text::contains).count();
            return new Scored(a, score);
        }).filter(s -> s.score() > 0).sorted(Comparator.comparingInt(Scored::score).reversed().thenComparing(s -> s.a().uses(), Comparator.reverseOrder())).limit(5).map(Scored::a).toList();
        List<Solved> solved = jdbc.sql("""
                select x.id, x.no, coalesce(d.brand || ' ' || d.model, x.item_name) as device, x.complaint, x.resolution, x.completed_at
                from ticket x left join device d on d.id = x.device_id
                where x.id <> :id and x.status = 'COMPLETED' and coalesce(trim(x.resolution), '') <> ''
                  and ((:g is not null and x.fault_group_id = :g) or (:m <> '' and lower(coalesce(d.brand || ' ' || d.model, x.item_name, '')) = lower(:m)))
                order by x.completed_at desc limit 5
                """).param("id", ticketId).param("g", t.getFaultGroupId(), Types.BIGINT).param("m", model.trim()).query(Solved.class).list();
        return new Suggestions(articles, solved, jdbc.sql("select article_id from kb_link where ticket_id = :t").param("t", ticketId).query(Long.class).list());
    }

    private Article find(long id) {
        return jdbc.sql(SELECT + " where a.id = :id").param("id", id).query(Article.class).optional().orElseThrow(() -> ApiException.notFound("Çözüm"));
    }

    private void topic(Long id) {
        if (id != null && jdbc.sql("select count(*) from definition where id = :i and kind = 'KB_TOPIC'").param("i", id).query(Long.class).single() == 0) throw ApiException.notFound("Konu");
    }

    private static JdbcClient.StatementSpec params(JdbcClient.StatementSpec sql, ArticleInput in) {
        return sql.param("topic", in.topicId(), Types.BIGINT).param("t", in.title().trim()).param("b", in.body().trim()).param("tags", in.tags() == null ? "" : in.tags().trim());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** Türkçe harfleri ve büyük-küçük farkını yok sayarak karşılaştırmak için. */
    private static String fold(String s) {
        return s.toLowerCase(Locale.forLanguageTag("tr")).replace('ı', 'i').replace('ö', 'o').replace('ü', 'u').replace('ş', 's').replace('ç', 'c').replace('ğ', 'g');
    }
}
