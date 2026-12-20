package com.derli.collab;

import com.derli.common.ApiException;
import com.derli.settings.Modules;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** Firmanın kendi eklediği alanlar. Değerler metin olarak saklanır, türüne göre denetlenir. */
@RestController
@RequestMapping("/api")
@Transactional
public class CustomFields {
    private static final Set<String> SERVICE = Set.of("TICKET", "DEVICE", "CONTRACT");
    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final Modules modules;
    private final Map<String, RecordAccess> records;
    private final com.derli.security.CurrentUser currentUser;

    CustomFields(JdbcClient jdbc, ObjectMapper json, Modules modules, List<RecordAccess> records, com.derli.security.CurrentUser currentUser) {
        this.currentUser = currentUser;
        this.jdbc = jdbc;
        this.json = json;
        this.modules = modules;
        this.records = records.stream().collect(Collectors.toMap(RecordAccess::entity, Function.identity()));
    }

    /** typeIds: yalnızca bu iş veya servis türlerinde görünür; boşsa hepsinde. */
    public record Field(Long id, String entity, String name, String kind, List<String> choices, List<Long> typeIds, boolean required, int sort, boolean active, boolean used) {}
    public record FieldInput(@NotNull @Pattern(regexp = "TASK|PROJECT|TICKET|CUSTOMER|DEVICE|PERSON|CONTRACT|ARTICLE") String entity, @NotBlank @Size(max = 80) String name,
                             @NotNull @Pattern(regexp = "TEXT|NUMBER|DATE|CHOICE|CHECK") String kind, @NotNull @Size(max = 100) List<@NotBlank @Size(max = 100) String> choices,
                             @NotNull List<@NotNull Long> typeIds, boolean required, @Min(0) @Max(10000) int sort, boolean active) {}
    public record Value(Field field, String value) {}
    public record ValueInput(@NotNull Long fieldId, @Size(max = 2000) String value) {}

    @GetMapping("/lookup/fields")
    public List<Field> all() {
        return jdbc.sql("""
                select f.id, f.entity, f.name, f.kind, f.choices::text, f.type_ids::text, f.required, f.sort, f.active, exists (select 1 from custom_value v where v.field_id = f.id)
                from custom_field f order by f.entity, f.sort, f.id
                """).query((rs, i) -> new Field(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), json.readValue(rs.getString(5), new TypeReference<List<String>>() {}),
                json.readValue(rs.getString(6), new TypeReference<List<Long>>() {}), rs.getBoolean(7), rs.getInt(8), rs.getBoolean(9), rs.getBoolean(10))).list();
    }

    @PostMapping("/definitions/fields")
    void create(@Valid @RequestBody FieldInput in) {
        check(in);
        params(jdbc.sql("insert into custom_field (entity, name, kind, choices, type_ids, required, sort, active) values (:e, :n, :k, cast(:c as jsonb), cast(:t as jsonb), :r, :s, :a)"), in)
                .param("e", in.entity()).param("k", in.kind()).update();
    }

    @PutMapping("/definitions/fields/{id}")
    void update(@PathVariable Long id, @Valid @RequestBody FieldInput in) {
        check(in);
        Field old = find(id);
        if (!old.entity().equals(in.entity())) throw ApiException.rule("Alanın yeri değiştirilemez, yeni bir alan ekleyin");
        if (old.used() && !old.kind().equals(in.kind())) throw ApiException.rule("Doldurulmuş alanın türü değiştirilemez, yeni bir alan ekleyin");
        params(jdbc.sql("update custom_field set name = :n, kind = :k, choices = cast(:c as jsonb), type_ids = cast(:t as jsonb), required = :r, sort = :s, active = :a where id = :id"), in)
                .param("k", in.kind()).param("id", id).update();
    }

    @DeleteMapping("/definitions/fields/{id}")
    void delete(@PathVariable Long id) {
        if (find(id).used()) throw ApiException.rule("Bu alan kayıtlarda dolu, silmek yerine pasife alın");
        jdbc.sql("delete from custom_field where id = :id").param("id", id).update();
    }

    public record ListValue(Long entityId, Long fieldId, String value) {}

    /** Bir varlığın bütün kayıtlarındaki ek alan değerleri; listelerde süzgeç, sütun ve gruplama için. Yalnızca ofis. */
    @GetMapping("/extra/{entity}")
    List<ListValue> listValues(@PathVariable String entity) {
        record(entity);
        var role = currentUser.get().getRole();
        if (role != com.derli.security.AppUser.Role.ADMIN && role != com.derli.security.AppUser.Role.OFFICE) throw ApiException.forbidden();
        return jdbc.sql("select v.entity_id, v.field_id, v.value from custom_value v join custom_field f on f.id = v.field_id where f.entity = :e and f.active").param("e", entity).query(ListValue.class).list();
    }

    @GetMapping("/extra/{entity}/{id}")
    List<Value> values(@PathVariable String entity, @PathVariable Long id) {
        RecordAccess r = record(entity);
        r.read(id);
        Map<Long, String> now = stored(entity, id);
        Long type = r.typeId(id);
        return all().stream().filter(f -> f.entity().equals(entity) && (shown(f, type) || now.containsKey(f.id()))).map(f -> new Value(f, now.get(f.id()))).toList();
    }

    @PutMapping("/extra/{entity}/{id}")
    void save(@PathVariable String entity, @PathVariable Long id, @Valid @RequestBody List<@Valid ValueInput> in) {
        RecordAccess r = record(entity);
        r.write(id);
        Long type = r.typeId(id);
        Map<Long, Field> fields = all().stream().filter(f -> f.entity().equals(entity)).collect(Collectors.toMap(Field::id, Function.identity()));
        for (ValueInput v : in) {
            Field f = Optional.ofNullable(fields.get(v.fieldId())).orElseThrow(() -> ApiException.notFound("Alan"));
            String value = v.value() == null ? "" : v.value().trim();
            if (value.isEmpty()) {
                if (f.required() && shown(f, type)) throw ApiException.rule(f.name() + " alanı boş bırakılamaz");
                jdbc.sql("delete from custom_value where field_id = :f and entity_id = :i").param("f", f.id()).param("i", id).update();
                continue;
            }
            if (!valid(f, value)) throw ApiException.rule(f.name() + " geçerli değil");
            jdbc.sql("insert into custom_value (field_id, entity_id, value) values (:f, :i, :v) on conflict (field_id, entity_id) do update set value = excluded.value").param("f", f.id())
                    .param("i", id).param("v", value).update();
        }
    }

    private static boolean shown(Field f, Long type) {
        return f.active() && (f.typeIds().isEmpty() || f.typeIds().contains(type));
    }

    private Map<Long, String> stored(String entity, Long id) {
        return jdbc.sql("select v.field_id, v.value from custom_value v join custom_field f on f.id = v.field_id where f.entity = :e and v.entity_id = :i").param("e", entity).param("i", id)
                .query((rs, n) -> Map.entry(rs.getLong(1), rs.getString(2))).list().stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    static boolean valid(Field f, String v) {
        try {
            return switch (f.kind()) {
                case "NUMBER" -> new BigDecimal(v) != null;
                case "DATE" -> LocalDate.parse(v) != null;
                case "CHOICE" -> f.choices().contains(v);
                case "CHECK" -> v.equals("true") || v.equals("false");
                default -> true;
            };
        } catch (NumberFormatException | DateTimeException e) {
            return false;
        }
    }

    private RecordAccess record(String entity) {
        RecordAccess r = records.get(entity);
        if (r == null || (SERVICE.contains(entity) && !modules.has(Modules.SERVIS))) throw ApiException.notFound("Kayıt türü");
        return r;
    }

    private Field find(Long id) {
        return all().stream().filter(f -> f.id().equals(id)).findFirst().orElseThrow(() -> ApiException.notFound("Alan"));
    }

    private static void check(FieldInput in) {
        if (in.kind().equals("CHOICE") && in.choices().isEmpty()) throw ApiException.rule("Seçenekleri yazın");
    }

    private JdbcClient.StatementSpec params(JdbcClient.StatementSpec q, FieldInput in) {
        return q.param("n", in.name().trim()).param("c", json.writeValueAsString(in.choices().stream().map(String::trim).distinct().toList())).param("t", json.writeValueAsString(in.typeIds()))
                .param("r", in.required()).param("s", in.sort()).param("a", in.active());
    }
}
