package com.derli.service;

import com.derli.common.ApiException;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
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
 * Servis kaydının durumları ve durumlar arası geçişler; Jira'daki iş akışı gibi firma kendi tanımlar (Ayarlar, Teknik servis).
 * Her durumun bir sınıfı vardır ({@link Ticket.Status}): programın kuralları (kapanınca fatura, iptalde parça, yeniden açma) sınıfa bakar,
 * ekranda ise firmanın verdiği ad görünür. Böylece "Yerinde işlemde", "Onay bekliyor" gibi durumlar kod değişmeden eklenir.
 * Cihazın nerede olduğu (atölyede, dış serviste, teslim edildi) durum değildir; ayrı tutulur.
 */
@RestController
@RequestMapping("/api/tickets/states")
@RequiredArgsConstructor
@Transactional
public class TicketStates {
    private final JdbcClient jdbc;
    private final CurrentUser currentUser;

    public record State(Long id, String name, Ticket.Status category, int sort, boolean active, boolean used) {}
    public record Transition(Long fromId, Long toId) {}
    public record Workflow(List<State> states, List<Transition> transitions) {}
    public record StateInput(@NotBlank @Size(max = 60) String name, @NotNull Ticket.Status category, @Min(0) @Max(10000) int sort, boolean active) {}

    @GetMapping
    @Transactional(readOnly = true)
    public Workflow get() {
        return new Workflow(jdbc.sql("select s.id, s.name, s.category, s.sort, s.active, exists (select 1 from ticket t where t.state_id = s.id) as used from ticket_state s order by s.sort, s.id").query(State.class).list(),
                jdbc.sql("select from_id, to_id from ticket_transition").query(Transition.class).list());
    }

    @PostMapping
    Map<String, Long> create(@Valid @RequestBody StateInput in) {
        admin();
        return Map.of("id", jdbc.sql("insert into ticket_state (name, category, sort, active) values (:n, :c, :s, :a) returning id").param("n", in.name().trim()).param("c", in.category().name()).param("s", in.sort()).param("a", in.active())
                .query(Long.class).single());
    }

    @PutMapping("/{id}")
    void update(@PathVariable long id, @Valid @RequestBody StateInput in) {
        admin();
        State old = find(id);
        if (old.used() && old.category() != in.category()) throw ApiException.rule("Bu durumda servis kaydı var; sınıfı değiştirilemez. Yeni bir durum ekleyin.");
        jdbc.sql("update ticket_state set name = :n, category = :c, sort = :s, active = :a where id = :i").param("n", in.name().trim()).param("c", in.category().name()).param("s", in.sort()).param("a", in.active()).param("i", id).update();
        required();
    }

    @DeleteMapping("/{id}")
    void delete(@PathVariable long id) {
        admin();
        if (find(id).used()) throw ApiException.rule("Bu durumda servis kaydı var; silmek yerine pasife alın");
        jdbc.sql("delete from ticket_state where id = :i").param("i", id).update();
        required();
    }

    /** Geçişlerin tamamını değiştirir. */
    @PutMapping("/transitions")
    void transitions(@RequestBody List<@Valid Transition> in) {
        admin();
        jdbc.sql("delete from ticket_transition").update();
        for (Transition t : in) {
            if (t.fromId() == null || t.toId() == null || t.fromId().equals(t.toId())) continue;
            State from = find(t.fromId());
            State to = find(t.toId());
            // Programın kuralı: iptal edilen kayıt açılmaz, tamamlanan yalnızca işleme geri döner, hiçbir kayıt "açık"a dönmez
            if (from.category() != to.category() && !from.category().canMoveTo(to.category())) throw ApiException.rule("\"%s\" durumundan \"%s\" durumuna geçiş olamaz".formatted(from.name(), to.name()));
            jdbc.sql("insert into ticket_transition (from_id, to_id) values (:f, :t) on conflict do nothing").param("f", t.fromId()).param("t", t.toId()).update();
        }
    }

    // ---- TicketService'in kullandıkları

    public State find(long id) {
        return get().states().stream().filter(s -> s.id() == id).findFirst().orElseThrow(() -> ApiException.notFound("Durum"));
    }

    /** Sınıfın ilk etkin durumu: yeni kayıt, iptal ve eski düğmeler bunu kullanır. */
    public State first(Ticket.Status category) {
        return get().states().stream().filter(s -> s.active() && s.category() == category).findFirst().orElseThrow(() -> ApiException.rule("Ayarlar'da bu sınıfta etkin bir durum yok: " + category));
    }

    public boolean allowed(Long fromId, long toId) {
        return fromId == null || jdbc.sql("select count(*) from ticket_transition where from_id = :f and to_id = :t").param("f", fromId).param("t", toId).query(Long.class).single() > 0;
    }

    private void required() {
        for (Ticket.Status c : List.of(Ticket.Status.OPEN, Ticket.Status.IN_PROGRESS, Ticket.Status.COMPLETED, Ticket.Status.CANCELLED)) first(c);
    }

    private void admin() {
        if (currentUser.get().getRole() != AppUser.Role.ADMIN) throw ApiException.forbidden();
    }
}
