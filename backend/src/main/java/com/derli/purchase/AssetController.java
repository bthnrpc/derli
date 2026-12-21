package com.derli.purchase;

import com.derli.common.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Demirbaş: kurumun yıllarca kullandığı, stokta satılmak için durmayan şeyler. Alış satırı "demirbaş" seçilince kendiliğinden açılır, elle de girilir.
 * Kimde ve hangi birimde olduğu tutulur; zimmetlenince çalışanın özlüğündeki zimmet listesinde de görünür (person_asset.asset_id).
 * Amortisman hesaplanmaz, muhasebe programına bırakılır.
 */
@RestController
@RequestMapping("/api/assets")
@RequiredArgsConstructor
@Transactional
public class AssetController {
    private final JdbcClient jdbc;
    private final com.derli.collab.Activity activity;

    public record Input(@NotBlank @Size(max = 200) String name, @Size(max = 80) String serialNo, @NotNull @PastOrPresent LocalDate acquiredOn,
                        @NotNull @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal cost, Long departmentId, @Size(max = 500) String note) {}
    public record Asset(Long id, String name, String serialNo, LocalDate acquiredOn, BigDecimal cost, Long purchaseId, String purchaseNo, Long departmentId, String departmentName,
                        Long personId, String personName, String status, LocalDate disposedOn, String note) {}
    /** Zimmet geçmişi: kimde, ne zamandan ne zamana. */
    public record Held(Long personId, String personName, LocalDate givenOn, LocalDate returnedOn) {}
    public record Detail(Asset asset, List<Held> history) {}
    public record Assign(@NotNull Long personId, @NotNull @PastOrPresent LocalDate day) {}
    public record Day(@NotNull @PastOrPresent LocalDate day, @Size(max = 300) String note) {}

    private static final String SELECT = """
            select a.id, a.name, a.serial_no, a.acquired_on, a.cost, a.purchase_id, p.no as purchase_no, a.department_id, d.name as department_name, a.person_id, pe.name as person_name, a.status, a.disposed_on, a.note
            from asset a left join purchase p on p.id = a.purchase_id left join department d on d.id = a.department_id left join person pe on pe.id = a.person_id
            """;

    @GetMapping
    List<Asset> list() {
        return jdbc.sql(SELECT + " order by (a.status = 'ACTIVE') desc, a.acquired_on desc, a.id desc limit 2000").query(Asset.class).list();
    }

    @GetMapping("/{id}")
    Detail get(@PathVariable Long id) {
        Asset a = jdbc.sql(SELECT + " where a.id = :id").param("id", id).query(Asset.class).optional().orElseThrow(() -> ApiException.notFound("Demirbaş"));
        return new Detail(a, jdbc.sql("select x.person_id, p.name as person_name, x.given_on, x.returned_on from person_asset x join person p on p.id = x.person_id where x.asset_id = :id order by x.given_on desc, x.id desc")
                .param("id", id).query(Held.class).list());
    }

    @PostMapping
    Detail create(@Valid @RequestBody Input in) {
        department(in);
        Long id = bind(jdbc.sql("insert into asset (name, serial_no, acquired_on, cost, department_id, note) values (:n, :s, :d, :c, :dep, :note) returning id"), in).query(Long.class).single();
        activity.log("ASSET", id, "Demirbaş kaydedildi");
        return get(id);
    }

    @PutMapping("/{id}")
    Detail update(@PathVariable Long id, @Valid @RequestBody Input in) {
        get(id);
        department(in);
        bind(jdbc.sql("update asset set name = :n, serial_no = :s, acquired_on = :d, cost = :c, department_id = :dep, note = :note where id = :id").param("id", id), in).update();
        // Çalışanın zimmet listesindeki ad ve seri no da güncel kalır
        jdbc.sql("update person_asset set name = :n, serial_no = :s where asset_id = :id").param("n", in.name().trim()).param("s", blank(in.serialNo()), Types.VARCHAR).param("id", id).update();
        return get(id);
    }

    /** Zimmetle: demirbaş bir çalışana verilir. Başkasındaysa önce ondan geri alınmış sayılır. */
    @PostMapping("/{id}/assign")
    Detail assign(@PathVariable Long id, @Valid @RequestBody Assign in) {
        Asset a = active(id);
        String person = jdbc.sql("select name from person where id = :p and active").param("p", in.personId()).query(String.class).optional().orElseThrow(() -> ApiException.notFound("Çalışan"));
        if (in.personId().equals(a.personId())) throw ApiException.rule("Demirbaş zaten bu kişide");
        close(id, in.day());
        jdbc.sql("insert into person_asset (person_id, name, serial_no, given_on, asset_id) values (:p, :n, :s, :g, :a)").param("p", in.personId()).param("n", a.name())
                .param("s", a.serialNo(), Types.VARCHAR).param("g", in.day()).param("a", id).update();
        jdbc.sql("update asset set person_id = :p where id = :id").param("p", in.personId()).param("id", id).update();
        activity.flow("ASSET", id, "Zimmetlendi: " + person);
        return get(id);
    }

    @PostMapping("/{id}/return")
    Detail giveBack(@PathVariable Long id, @Valid @RequestBody Day in) {
        Asset a = active(id);
        if (a.personId() == null) throw ApiException.rule("Demirbaş kimsede değil");
        close(id, in.day());
        jdbc.sql("update asset set person_id = null where id = :id").param("id", id).update();
        activity.flow("ASSET", id, "Geri alındı: " + a.personName());
        return get(id);
    }

    /** Hurdaya ayrıldı, satıldı, kayboldu: kayıt silinmez, kullanım dışı olur. */
    @PostMapping("/{id}/dispose")
    Detail dispose(@PathVariable Long id, @Valid @RequestBody Day in) {
        Asset a = active(id);
        if (a.personId() != null) throw ApiException.rule("Demirbaş " + a.personName() + " üzerinde zimmetli. Önce geri alın");
        jdbc.sql("update asset set status = 'DISPOSED', disposed_on = :d where id = :id").param("d", in.day()).param("id", id).update();
        activity.flow("ASSET", id, "Kullanım dışı" + (in.note() == null || in.note().isBlank() ? "" : ": " + in.note().trim()));
        return get(id);
    }

    @PostMapping("/{id}/restore")
    Detail restore(@PathVariable Long id) {
        if (jdbc.sql("update asset set status = 'ACTIVE', disposed_on = null where id = :id and status = 'DISPOSED'").param("id", id).update() == 0) throw ApiException.rule("Demirbaş zaten kullanımda");
        activity.flow("ASSET", id, "Yeniden kullanıma alındı");
        return get(id);
    }

    private Asset active(Long id) {
        Asset a = get(id).asset();
        if (!a.status().equals("ACTIVE")) throw ApiException.rule("Kullanım dışı demirbaşta işlem yapılamaz");
        return a;
    }

    private void close(Long id, LocalDate day) {
        if (jdbc.sql("select count(*) from person_asset where asset_id = :a and returned_on is null and given_on > :d").param("a", id).param("d", day).query(Long.class).single() > 0)
            throw ApiException.rule("Tarih, demirbaşın verildiği günden önce olamaz");
        jdbc.sql("update person_asset set returned_on = :d where asset_id = :a and returned_on is null").param("d", day).param("a", id).update();
    }

    private void department(Input in) {
        if (in.departmentId() != null && jdbc.sql("select count(*) from department where id = :i").param("i", in.departmentId()).query(Long.class).single() == 0) throw ApiException.notFound("Birim");
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private JdbcClient.StatementSpec bind(JdbcClient.StatementSpec q, Input in) {
        return q.param("n", in.name().trim()).param("s", blank(in.serialNo()), Types.VARCHAR).param("d", in.acquiredOn()).param("c", in.cost()).param("dep", in.departmentId(), Types.BIGINT).param("note", blank(in.note()), Types.VARCHAR);
    }
}
