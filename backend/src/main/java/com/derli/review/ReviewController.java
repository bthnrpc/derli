package com.derli.review;

import com.derli.collab.Activity;
import com.derli.collab.RecordAccess;
import com.derli.common.ApiException;
import com.derli.security.Access;
import com.derli.security.CurrentUser;
import com.derli.work.Notifier;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Performans değerlendirmesi: dönem açılır, her çalışana bir değerlendirme doğar. Değerlendiren (çalışanın amiri; yoksa dönemi açan) hedefleri yazar,
 * dönem sonunda hedeflere ve ölçütlere (tanım listesi PERF_CRITERION) 1-5 puan verir; çalışan kendi değerlendirmesini ve hedeflerin sonucunu yazar.
 * "Tamamla ve paylaş" denince puan hesaplanır ve çalışan görür; ondan önce çalışan yalnızca hedeflerini görür.
 * Puan = hedef puanı (ağırlıklı ortalama) x hedef payı + ölçüt puanı (ortalama) x kalan; biri yoksa diğeri. Puan ücrete, izne ya da başka bir kayda bağlanmaz.
 * Kim görür: "bütün değerlendirmeleri görür" izni olan hepsini; değerlendiren kendi değerlendirdiklerini; çalışan yalnızca kendisininkini.
 */
@RestController
@RequestMapping("/api/reviews")
@RequiredArgsConstructor
@Transactional
public class ReviewController {
    private static final String R_COLS = """
            select r.id, r.cycle_id, c.name as cycle_name, r.person_id, p.name as person_name, d.name as department, r.reviewer_user_id, u.full_name as reviewer, r.status, r.score,
                   (r.self_note is not null) as self_done, (select count(*) from review_goal g where g.review_id = r.id) as goals, r.shared_at, p.user_id as person_user_id
            from review r join review_cycle c on c.id = r.cycle_id join person p on p.id = r.person_id left join department d on d.id = p.department_id left join app_user u on u.id = r.reviewer_user_id
            """;

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final Access access;
    private final Activity activity;
    private final Notifier notifier;

    public record Cycle(Long id, String name, LocalDate fromDay, LocalDate toDay, String status, boolean selfReview, int goalShare, long total, long done, BigDecimal average) {}
    public record CycleInput(@NotBlank @Size(max = 160) String name, @NotNull LocalDate fromDay, @NotNull LocalDate toDay, Boolean selfReview, @Min(0) @Max(100) Integer goalShare) {}
    public record Row(Long id, Long cycleId, String cycleName, Long personId, String personName, String department, Long reviewerUserId, String reviewer, String status, BigDecimal score, boolean selfDone, long goals,
                      Instant sharedAt, Long personUserId) {}
    public record CycleView(Cycle cycle, List<Row> reviews, boolean manager) {}
    public record Goal(Long id, String title, int weight, String target, String result, Integer score) {}
    public record Score(Long criterionId, String criterion, Integer score, String note) {}
    /** canEdit: değerlendiren olarak yazabilir. canSelf: çalışan olarak kendi değerlendirmesini yazabilir. shared: puanlar görünür. */
    public record Detail(Row review, Cycle cycle, List<Goal> goals, List<Score> scores, String selfNote, String summary, BigDecimal goalScore, BigDecimal criteriaScore, boolean canEdit, boolean canSelf, boolean shared, boolean mine) {}
    public record GoalInput(@NotBlank @Size(max = 300) String title, @Min(1) @Max(100) Integer weight, @Size(max = 500) String target, @Size(max = 500) String result, @Min(1) @Max(5) Integer score) {}
    public record ScoreInput(@NotNull Long criterionId, @Min(1) @Max(5) Integer score, @Size(max = 500) String note) {}
    public record ReviewInput(@Size(max = 4000) String summary, @Size(max = 60) List<@Valid ScoreInput> scores, Long reviewerUserId) {}
    public record ResultInput(@NotNull Long goalId, @Size(max = 500) String result) {}
    public record SelfInput(@Size(max = 4000) String selfNote, @Size(max = 100) List<@Valid ResultInput> results) {}
    public record Named(Long id, String name) {}

    private boolean wide() {
        return access.has("performans.hepsi");
    }

    private Long me() {
        return currentUser.get().getId();
    }

    // ---- Dönemler

    private static final String C_COLS = """
            select c.id, c.name, c.from_day, c.to_day, c.status, c.self_review, c.goal_share, (select count(*) from review r where r.cycle_id = c.id) as total,
                   (select count(*) from review r where r.cycle_id = c.id and r.status = 'DONE') as done, (select round(avg(r.score), 2) from review r where r.cycle_id = c.id and r.status = 'DONE') as average
            from review_cycle c
            """;

    /** İzni olan bütün dönemleri, olmayan yalnızca değerlendirdiği ya da değerlendirildiği dönemleri görür. Ortalama puan yalnızca izni olana gider. */
    @GetMapping("/cycles")
    @Transactional(readOnly = true)
    List<Cycle> cycles() {
        boolean wide = wide();
        return jdbc.sql(C_COLS + " where :wide or exists (select 1 from review r join person p on p.id = r.person_id where r.cycle_id = c.id and (r.reviewer_user_id = :me or p.user_id = :me)) order by c.from_day desc, c.id desc limit 200")
                .param("wide", wide).param("me", me()).query(Cycle.class).list().stream().map(c -> wide ? c : new Cycle(c.id(), c.name(), c.fromDay(), c.toDay(), c.status(), c.selfReview(), c.goalShare(), 0, 0, null)).toList();
    }

    private Cycle cycle(Long id) {
        return jdbc.sql(C_COLS + " where c.id = :id").param("id", id).query(Cycle.class).optional().orElseThrow(() -> ApiException.notFound("Dönem"));
    }

    @GetMapping("/cycles/{id}")
    @Transactional(readOnly = true)
    CycleView view(@PathVariable Long id) {
        Cycle c = cycle(id);
        boolean wide = wide();
        List<Row> rows = jdbc.sql(R_COLS + " where r.cycle_id = :c and (:wide or r.reviewer_user_id = :me or p.user_id = :me) order by tr_norm(coalesce(d.name, 'zzz')), tr_norm(p.name)").param("c", id).param("wide", wide).param("me", me())
                .query(Row.class).list().stream().map(this::masked).toList();
        if (!wide && rows.isEmpty()) throw ApiException.forbidden();
        return new CycleView(wide ? c : new Cycle(c.id(), c.name(), c.fromDay(), c.toDay(), c.status(), c.selfReview(), c.goalShare(), 0, 0, null), rows, wide);
    }

    /** Çalışan, paylaşılmamış kendi değerlendirmesinin puanını listede de göremez. */
    private Row masked(Row r) {
        boolean own = me().equals(r.personUserId()) && !me().equals(r.reviewerUserId());
        return own && !r.status().equals("DONE") ? new Row(r.id(), r.cycleId(), r.cycleName(), r.personId(), r.personName(), r.department(), r.reviewerUserId(), r.reviewer(), r.status(), null, r.selfDone(), r.goals(), r.sharedAt(), r.personUserId()) : r;
    }

    /** Dönem açılınca her etkin çalışana bir değerlendirme doğar; değerlendiren çalışanın amiridir (bölüm yöneticisi), yoksa dönemi açan. */
    @PostMapping("/cycles")
    CycleView create(@Valid @RequestBody CycleInput in) {
        if (in.toDay().isBefore(in.fromDay())) throw ApiException.rule("Dönemin sonu başından önce olamaz");
        Long id = jdbc.sql("insert into review_cycle (name, from_day, to_day, self_review, goal_share) values (:n, :f, :t, :s, :g) returning id").param("n", in.name().trim()).param("f", in.fromDay()).param("t", in.toDay())
                .param("s", in.selfReview() == null || in.selfReview()).param("g", in.goalShare() == null ? 50 : in.goalShare()).query(Long.class).single();
        fill(id);
        return view(id);
    }

    @PutMapping("/cycles/{id}")
    CycleView update(@PathVariable Long id, @Valid @RequestBody CycleInput in) {
        cycle(id);
        if (in.toDay().isBefore(in.fromDay())) throw ApiException.rule("Dönemin sonu başından önce olamaz");
        jdbc.sql("update review_cycle set name = :n, from_day = :f, to_day = :t, self_review = :s, goal_share = :g where id = :id").param("n", in.name().trim()).param("f", in.fromDay()).param("t", in.toDay())
                .param("s", in.selfReview() == null || in.selfReview()).param("g", in.goalShare() == null ? 50 : in.goalShare()).param("id", id).update();
        return view(id);
    }

    /** Dönem açıldıktan sonra işe girenleri ekler; var olan değerlendirmelere dokunmaz. */
    @PostMapping("/cycles/{id}/people")
    CycleView sync(@PathVariable Long id) {
        if (!cycle(id).status().equals("OPEN")) throw ApiException.rule("Kapalı döneme çalışan eklenmez");
        fill(id);
        return view(id);
    }

    private void fill(Long cycle) {
        jdbc.sql("""
                insert into review (cycle_id, person_id, reviewer_user_id)
                select :c, p.id, coalesce(
                    (select m.user_id from department d join person m on m.id = d.manager_id where d.id = p.department_id and m.id <> p.id and m.user_id is not null),
                    (select m.user_id from department d join department up on up.id = d.parent_id join person m on m.id = up.manager_id where d.id = p.department_id and m.id <> p.id and m.user_id is not null),
                    :me)
                from person p where p.active and (p.left_on is null or p.left_on >= current_date) on conflict (cycle_id, person_id) do nothing
                """).param("c", cycle).param("me", me()).update();
    }

    @PostMapping("/cycles/{id}/close")
    CycleView close(@PathVariable Long id) {
        jdbc.sql("update review_cycle set status = 'CLOSED' where id = :id").param("id", cycle(id).id()).update();
        return view(id);
    }

    @PostMapping("/cycles/{id}/reopen")
    CycleView reopenCycle(@PathVariable Long id) {
        jdbc.sql("update review_cycle set status = 'OPEN' where id = :id").param("id", cycle(id).id()).update();
        return view(id);
    }

    @DeleteMapping("/cycles/{id}")
    void delete(@PathVariable Long id) {
        if (cycle(id).done() > 0) throw ApiException.rule("Bu dönemde tamamlanmış değerlendirme var; silmek yerine kapatın");
        jdbc.sql("delete from review_cycle where id = :id").param("id", id).update();
    }

    @GetMapping("/reviewers")
    @Transactional(readOnly = true)
    List<Named> reviewers() {
        return jdbc.sql("select a.id, a.full_name as name from app_user a where a.active and " + Access.sqlCan("a", Access.PERFORMANS) + " order by a.full_name").query(Named.class).list();
    }

    // ---- Değerlendirme

    /** Çalışanın kendi değerlendirmeleri (bütün dönemler). */
    @GetMapping("/mine")
    @Transactional(readOnly = true)
    List<Row> mine() {
        return jdbc.sql(R_COLS + " where p.user_id = :me order by c.from_day desc, r.id desc limit 100").param("me", me()).query(Row.class).list().stream().map(this::masked).toList();
    }

    /** Benim değerlendireceklerim: açık dönemlerde tamamlanmamış olanlar (ana ekran ve liste için). */
    @GetMapping("/todo")
    @Transactional(readOnly = true)
    List<Row> todo() {
        return jdbc.sql(R_COLS + " where r.reviewer_user_id = :me and r.status = 'DRAFT' and c.status = 'OPEN' order by c.to_day, tr_norm(p.name) limit 200").param("me", me()).query(Row.class).list();
    }

    private Row row(Long id) {
        Row r = jdbc.sql(R_COLS + " where r.id = :id").param("id", id).query(Row.class).optional().orElseThrow(() -> ApiException.notFound("Değerlendirme"));
        if (!wide() && !me().equals(r.reviewerUserId()) && !me().equals(r.personUserId())) throw ApiException.forbidden();
        return r;
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public Detail get(@PathVariable Long id) {
        Row r = row(id);
        Cycle c = cycle(r.cycleId());
        boolean mine = me().equals(r.personUserId());
        // Kişi kendi değerlendirmesinin puanını paylaşılmadan göremez ve yazamaz (izni olsa da); tek istisna değerlendireni de kendisi olarak seçilmişse
        boolean reviewer = judge(r);
        boolean shared = r.status().equals("DONE");
        boolean seeScores = reviewer || shared;
        List<Goal> goals = jdbc.sql("select id, title, weight, target, result, score from review_goal where review_id = :r order by id").param("r", id).query(Goal.class).list();
        List<Score> scores = jdbc.sql("""
                select d.id as criterion_id, d.name as criterion, s.score, s.note from definition d left join review_score s on s.criterion_id = d.id and s.review_id = :r
                where d.kind = 'PERF_CRITERION' and (d.active or s.score is not null) order by d.sort, d.name
                """).param("r", id).query(Score.class).list();
        Object[] x = jdbc.sql("select self_note, summary from review where id = :id").param("id", id).query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2)}).single();
        if (!seeScores) {
            goals = goals.stream().map(g -> new Goal(g.id(), g.title(), g.weight(), g.target(), g.result(), null)).toList();
            scores = scores.stream().map(s -> new Score(s.criterionId(), s.criterion(), null, null)).toList();
        }
        boolean open = c.status().equals("OPEN");
        return new Detail(seeScores ? r : masked(r), wide() ? c : new Cycle(c.id(), c.name(), c.fromDay(), c.toDay(), c.status(), c.selfReview(), c.goalShare(), 0, 0, null), goals, scores, (String) x[0], seeScores ? (String) x[1] : null,
                seeScores ? goalScore(goals) : null, seeScores ? criteriaScore(scores) : null, reviewer && open && !shared, mine && open && !shared && c.selfReview(), shared, mine);
    }

    private boolean judge(Row r) {
        if (me().equals(r.reviewerUserId())) return true;
        return wide() && !me().equals(r.personUserId());
    }

    private Row editable(Long id) {
        Row r = row(id);
        if (!judge(r)) throw new ApiException(HttpStatus.FORBIDDEN, "Bu değerlendirmeyi yalnızca değerlendiren kişi yazabilir");
        if (!cycle(r.cycleId()).status().equals("OPEN")) throw ApiException.rule("Dönem kapanmış; değerlendirme değişmez");
        if (r.status().equals("DONE")) throw ApiException.rule("Tamamlanmış değerlendirme değişmez; önce yeniden açın");
        return r;
    }

    @PutMapping("/{id}")
    Detail save(@PathVariable Long id, @Valid @RequestBody ReviewInput in) {
        editable(id);
        jdbc.sql("update review set summary = :s where id = :id").param("s", blank(in.summary()), Types.VARCHAR).param("id", id).update();
        if (in.reviewerUserId() != null && wide()) jdbc.sql("update review set reviewer_user_id = :u where id = :id").param("u", in.reviewerUserId()).param("id", id).update();
        if (in.scores() != null) for (ScoreInput s : in.scores()) {
            if (jdbc.sql("select count(*) from definition where id = :i and kind = 'PERF_CRITERION'").param("i", s.criterionId()).query(Long.class).single() == 0) throw ApiException.notFound("Ölçüt");
            if (s.score() == null) jdbc.sql("delete from review_score where review_id = :r and criterion_id = :c").param("r", id).param("c", s.criterionId()).update();
            else jdbc.sql("insert into review_score (review_id, criterion_id, score, note) values (:r, :c, :s, :n) on conflict (review_id, criterion_id) do update set score = excluded.score, note = excluded.note")
                    .param("r", id).param("c", s.criterionId()).param("s", s.score()).param("n", blank(s.note()), Types.VARCHAR).update();
        }
        return get(id);
    }

    @PostMapping("/{id}/goals")
    Detail addGoal(@PathVariable Long id, @Valid @RequestBody GoalInput in) {
        editable(id);
        jdbc.sql("insert into review_goal (review_id, title, weight, target, result, score) values (:r, :t, :w, :g, :x, :s)").param("r", id).param("t", in.title().trim()).param("w", in.weight() == null ? 1 : in.weight())
                .param("g", blank(in.target()), Types.VARCHAR).param("x", blank(in.result()), Types.VARCHAR).param("s", in.score(), Types.SMALLINT).update();
        return get(id);
    }

    @PutMapping("/{id}/goals/{goalId}")
    Detail saveGoal(@PathVariable Long id, @PathVariable Long goalId, @Valid @RequestBody GoalInput in) {
        editable(id);
        if (jdbc.sql("update review_goal set title = :t, weight = :w, target = :g, result = :x, score = :s where id = :gid and review_id = :r").param("t", in.title().trim()).param("w", in.weight() == null ? 1 : in.weight())
                .param("g", blank(in.target()), Types.VARCHAR).param("x", blank(in.result()), Types.VARCHAR).param("s", in.score(), Types.SMALLINT).param("gid", goalId).param("r", id).update() == 0) throw ApiException.notFound("Hedef");
        return get(id);
    }

    @DeleteMapping("/{id}/goals/{goalId}")
    Detail deleteGoal(@PathVariable Long id, @PathVariable Long goalId) {
        editable(id);
        jdbc.sql("delete from review_goal where id = :gid and review_id = :r").param("gid", goalId).param("r", id).update();
        return get(id);
    }

    /** Çalışanın kendi değerlendirmesi: genel yazı ve hedeflerin sonucu. Puan veremez. */
    @PutMapping("/{id}/self")
    Detail self(@PathVariable Long id, @Valid @RequestBody SelfInput in) {
        Row r = row(id);
        Cycle c = cycle(r.cycleId());
        if (!me().equals(r.personUserId())) throw new ApiException(HttpStatus.FORBIDDEN, "Kendi değerlendirmenizi yalnızca siz yazabilirsiniz");
        if (!c.selfReview()) throw ApiException.rule("Bu dönemde çalışanın kendi değerlendirmesi istenmiyor");
        if (!c.status().equals("OPEN") || r.status().equals("DONE")) throw ApiException.rule("Değerlendirme tamamlanmış; değişmez");
        jdbc.sql("update review set self_note = :s where id = :id").param("s", blank(in.selfNote()), Types.VARCHAR).param("id", id).update();
        if (in.results() != null) for (ResultInput x : in.results())
            jdbc.sql("update review_goal set result = :x where id = :g and review_id = :r").param("x", blank(x.result()), Types.VARCHAR).param("g", x.goalId()).param("r", id).update();
        if (r.reviewerUserId() != null && !r.selfDone() && blank(in.selfNote()) != null) notifier.send(List.of(r.reviewerUserId()), r.personName() + " kendi değerlendirmesini yazdı: " + r.cycleName(), "/performans/degerlendirme/" + id);
        return get(id);
    }

    /** Tamamla ve paylaş: puan hesaplanır, çalışan görür. En az bir hedef ya da ölçüt puanlanmış olmalıdır. */
    @PostMapping("/{id}/done")
    Detail done(@PathVariable Long id) {
        Row r = editable(id);
        Detail d = get(id);
        BigDecimal g = goalScore(d.goals()), k = criteriaScore(d.scores());
        if (g == null && k == null) throw ApiException.rule("Tamamlamak için en az bir hedefe ya da ölçüte puan verin");
        int share = d.cycle().goalShare();
        BigDecimal score = g == null ? k : k == null ? g : g.multiply(BigDecimal.valueOf(share)).add(k.multiply(BigDecimal.valueOf(100 - share))).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        jdbc.sql("update review set status = 'DONE', score = :s, shared_at = now() where id = :id").param("s", score).param("id", id).update();
        activity.flow("REVIEW", id, "Değerlendirme tamamlandı ve çalışanla paylaşıldı");
        if (r.personUserId() != null && !r.personUserId().equals(me())) notifier.send(List.of(r.personUserId()), "Değerlendirmeniz tamamlandı: " + r.cycleName(), "/performans/degerlendirme/" + id);
        return get(id);
    }

    @PostMapping("/{id}/reopen")
    Detail reopen(@PathVariable Long id) {
        Row r = row(id);
        if (!judge(r)) throw ApiException.forbidden();
        if (!r.status().equals("DONE")) throw ApiException.rule("Değerlendirme zaten açık");
        if (!cycle(r.cycleId()).status().equals("OPEN")) throw ApiException.rule("Dönem kapanmış; önce dönemi yeniden açın");
        jdbc.sql("update review set status = 'DRAFT', score = null, shared_at = null where id = :id").param("id", id).update();
        activity.flow("REVIEW", id, "Değerlendirme yeniden açıldı");
        return get(id);
    }

    private static BigDecimal goalScore(List<Goal> goals) {
        long weight = goals.stream().filter(g -> g.score() != null).mapToLong(Goal::weight).sum();
        if (weight == 0) return null;
        return BigDecimal.valueOf(goals.stream().filter(g -> g.score() != null).mapToLong(g -> (long) g.score() * g.weight()).sum()).divide(BigDecimal.valueOf(weight), 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal criteriaScore(List<Score> scores) {
        List<Integer> given = scores.stream().map(Score::score).filter(Objects::nonNull).toList();
        if (given.isEmpty()) return null;
        return BigDecimal.valueOf(given.stream().mapToInt(x -> x).sum()).divide(BigDecimal.valueOf(given.size()), 2, RoundingMode.HALF_UP);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    @Configuration
    static class Records {
        /** Not ve geçmiş paneli değerlendirenindir: değerlendiren ve izni olan görür; çalışan kendi değerlendirmesinin notlarını görmez. */
        @Bean
        RecordAccess reviewRecord(JdbcClient jdbc, CurrentUser currentUser, Access access) {
            return new RecordAccess() {
                @Override
                public String entity() {
                    return "REVIEW";
                }

                @Override
                public void read(Long id) {
                    Long me = currentUser.get().getId();
                    if (jdbc.sql("select count(*) from review r join person p on p.id = r.person_id where r.id = :id and (r.reviewer_user_id = :me or (:wide and p.user_id is distinct from :me))").param("id", id)
                            .param("wide", access.has("performans.hepsi")).param("me", me).query(Long.class).single() == 0) throw ApiException.notFound("Kayıt");
                }

                @Override
                public boolean comments() {
                    return true;
                }

                @Override
                public String title(Long id) {
                    return jdbc.sql("select c.name || ', ' || p.name from review r join review_cycle c on c.id = r.cycle_id join person p on p.id = r.person_id where r.id = :id").param("id", id).query(String.class).optional().orElse("Değerlendirme");
                }

                @Override
                public String link(Long id) {
                    return "/performans/degerlendirme/" + id;
                }

                @Override
                public boolean visibleTo(Long id, Long userId) {
                    return jdbc.sql("select count(*) from review r where r.id = :id and r.reviewer_user_id = :u").param("id", id).param("u", userId).query(Long.class).single() > 0;
                }
            };
        }
    }
}
