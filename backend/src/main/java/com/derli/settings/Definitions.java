package com.derli.settings;

import com.derli.common.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Müşterinin kendi düzenlediği listeler: ürün türü, birim, servis türü, ödeme yöntemi, müşteri grubu. */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@Transactional
public class Definitions {
    public enum Kind { PRODUCT_TYPE, UNIT, TICKET_TYPE, PAYMENT_METHOD, CUSTOMER_GROUP, TASK_TYPE, EXPENSE_TYPE, LEAVE_TYPE, DOCUMENT_TYPE, EMPLOYMENT_TYPE, CONTRACT_TYPE, WORKSHOP_STAGE, FAULT_GROUP, KB_TOPIC, CUSTOMER_SOURCE, REQUEST_TYPE, LEAD_STAGE, LEAD_LOST_REASON, HELP_TYPE, WORK_PLACE, PAY_ITEM, RECRUIT_STAGE, PERF_CRITERION }

    private final JdbcClient jdbc;

    /** used: en az bir kayıtta kullanılıyor; silinemez, yalnızca pasife alınır. */
    /** cash: ödeme yöntemi bir kasaya bağlı (nakit); tahsilatta gönderen hesap yalnızca bankaya gelen parada sorulur. */
    public record Definition(Long id, Kind kind, String name, String behavior, int sort, boolean active, boolean used, Boolean cash) {}
    public record Input(@NotNull Kind kind, @NotBlank @Size(max = 80) String name, @Pattern(regexp = "REPAIR|MAINTENANCE|OTHER|ANNUAL|PAID|UNPAID|COMP|REFERRAL|STAFF|PURCHASE|LEAVE|EXPENSE|WON|LOST|EARN|CUT|NONE") String behavior,
                        @Min(0) @Max(10000) int sort, boolean active) {}

    /** Formlardaki seçimler için; teknisyen de okuyabilir. */
    @GetMapping("/lookup/definitions")
    public List<Definition> all() {
        return jdbc.sql("""
                select d.id, d.kind, d.name, d.behavior, d.sort, d.active, case d.kind
                    when 'PRODUCT_TYPE' then exists (select 1 from product x where x.type_id = d.id)
                    when 'UNIT' then exists (select 1 from product x where x.unit = d.name)
                    when 'TICKET_TYPE' then exists (select 1 from ticket x where x.type_id = d.id)
                    when 'EXPENSE_TYPE' then exists (select 1 from purchase_line x where x.expense_type_id = d.id)
                    when 'DOCUMENT_TYPE' then exists (select 1 from person_document x where x.type_id = d.id)
                    when 'EMPLOYMENT_TYPE' then exists (select 1 from person x where x.employment_type_id = d.id)
                    when 'LEAVE_TYPE' then exists (select 1 from leave_request x where x.type_id = d.id)
                    when 'TASK_TYPE' then exists (select 1 from task x where x.type_id = d.id)
                    when 'CUSTOMER_GROUP' then exists (select 1 from customer x where x.group_id = d.id)
                    when 'CONTRACT_TYPE' then exists (select 1 from contract x where x.type_id = d.id)
                    when 'WORKSHOP_STAGE' then exists (select 1 from ticket x where x.stage_id = d.id)
                    when 'FAULT_GROUP' then exists (select 1 from ticket x where x.fault_group_id = d.id) or exists (select 1 from kb_article x where x.fault_group_id = d.id)
                    when 'CUSTOMER_SOURCE' then exists (select 1 from customer x where x.source_id = d.id)
                    when 'KB_TOPIC' then exists (select 1 from kb_article x where x.topic_id = d.id)
                    when 'WORK_PLACE' then exists (select 1 from work_place_plan x where x.place_id = d.id) or exists (select 1 from person_place_default x where x.place_id = d.id)
                    when 'PAY_ITEM' then exists (select 1 from payroll_item x where x.type_id = d.id)
                    when 'RECRUIT_STAGE' then exists (select 1 from candidate x where x.stage_id = d.id)
                    when 'PERF_CRITERION' then exists (select 1 from review_score x where x.criterion_id = d.id)
                    else false end as used,
                    (select a.kind = 'CASH' from money_account a where a.id = d.account_id) as cash
                from definition d order by d.kind, d.sort, d.id
                """).query(Definition.class).list();
    }

    public Map<Long, String> names() {
        return jdbc.sql("select id, name from definition").query((rs, i) -> Map.entry(rs.getLong(1), rs.getString(2))).list().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** Türü tutmayan veya pasif tanım yeni kayıtta kullanılamaz. */
    public Definition require(Kind kind, Long id, String what) {
        return jdbc.sql("select d.id, d.kind, d.name, d.behavior, d.sort, d.active, false as used, (select a.kind = 'CASH' from money_account a where a.id = d.account_id) as cash from definition d where d.id = :i and d.kind = :k")
                .param("i", id).param("k", kind.name()).query(Definition.class).optional().orElseThrow(() -> ApiException.notFound(what));
    }

    /** Kullanım bilgisi (used) gereken yerler için: tanım listesinin tamamından okunur. */
    private Definition withUsage(Kind kind, Long id, String what) {
        return all().stream().filter(d -> d.kind() == kind && d.id().equals(id)).findFirst().orElseThrow(() -> ApiException.notFound(what));
    }

    @PostMapping("/definitions")
    Definition create(@Valid @RequestBody Input in) {
        Long id = jdbc.sql("insert into definition (kind, name, behavior, sort, active) values (:k, :n, :b, :s, :a) returning id")
                .param("k", in.kind().name()).param("n", in.name().trim()).param("b", behavior(in)).param("s", in.sort()).param("a", in.active())
                .query(Long.class).single();
        return withUsage(in.kind(), id, "Tanım");
    }

    @PutMapping("/definitions/{id}")
    Definition update(@PathVariable Long id, @Valid @RequestBody Input in) {
        Definition old = withUsage(in.kind(), id, "Tanım");
        // Birim adı üründe metin olarak durur, birlikte değişir
        if (in.kind() == Kind.UNIT) jdbc.sql("update product set unit = :n where unit = :o").param("n", in.name().trim()).param("o", old.name()).update();
        if (old.used() && in.kind() != Kind.CUSTOMER_SOURCE && behavior(in) != null && !behavior(in).equals(old.behavior()))
            throw ApiException.rule("Kullanılmış türün davranışı değiştirilemez, yeni bir tür ekleyin");
        jdbc.sql("update definition set name = :n, behavior = :b, sort = :s, active = :a where id = :id").param("n", in.name().trim())
                .param("b", behavior(in)).param("s", in.sort()).param("a", in.active()).param("id", id).update();
        return withUsage(in.kind(), id, "Tanım");
    }

    @DeleteMapping("/definitions/{id}")
    void delete(@PathVariable Long id) {
        Definition d = all().stream().filter(x -> x.id().equals(id)).findFirst().orElseThrow(() -> ApiException.notFound("Tanım"));
        if (d.used()) throw ApiException.rule("Bu tanım kayıtlarda kullanılıyor, silmek yerine pasife alın");
        jdbc.sql("delete from definition where id = :id").param("id", id).update();
    }

    private static String behavior(Input in) {
        return switch (in.kind()) {
            case TICKET_TYPE -> in.behavior() != null && in.behavior().matches("REPAIR|MAINTENANCE") ? in.behavior() : "OTHER";
            case CUSTOMER_SOURCE -> in.behavior() != null && in.behavior().matches("REFERRAL|STAFF") ? in.behavior() : null;
            case LEAVE_TYPE -> in.behavior() != null && in.behavior().matches("ANNUAL|UNPAID|COMP") ? in.behavior() : "PAID";
            case PAY_ITEM -> "CUT".equals(in.behavior()) ? "CUT" : "EARN";
            default -> null;
        };
    }
}
