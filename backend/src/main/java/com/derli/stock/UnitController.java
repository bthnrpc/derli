package com.derli.stock;

import com.derli.common.ApiException;
import com.derli.security.Access;
import com.derli.security.CurrentUser;
import com.derli.settings.Features;
import com.derli.settings.Modules;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Seri ve parti izleme (Stok'un ek özelliği "seri"): ürün ya tek tek seri numarasıyla ya da parti numarası ve son kullanma tarihiyle izlenir.
 * Kayıt stok miktarını değiştirmez (miktarı yalnızca StockService yazar); hangi seri ya da partinin stokta olduğunu, hangisinin hangi satışa ya da
 * servis kaydına gittiğini söyler. Bu yüzden zorunlu değildir: satış seri seçilmeden de tamamlanır, ekranda eksik olan gösterilir.
 * Yönetim uçları (/api/stock-units) stok yetkisi ister; satışa ve servise seri bağlama (/api/unit-uses) satış ya da servis yetkisiyle de yapılır.
 */
@RestController
@RequiredArgsConstructor
@Transactional
public class UnitController {
    private final JdbcClient jdbc;
    private final Features features;
    private final CurrentUser currentUser;
    private final Access access;
    private final Modules modules;

    public record Use(Long id, Long unitId, String code, BigDecimal qty, String kind, Long refId, String refNo, Long customerId, String customer, String note, Instant usedAt, String usedBy) {}
    public record Unit(Long id, Long productId, String productName, String code, LocalDate expiresOn, BigDecimal qty, BigDecimal leftQty, String note, Instant createdAt) {}
    public record ProductUnits(String mode, BigDecimal stockQty, BigDecimal registered, List<Unit> units, List<Use> uses) {}
    public record Mode(@Pattern(regexp = "SERIAL|LOT") String mode) {}
    public record Add(@Size(max = 20000) String codes, @Size(max = 80) String code, @Positive @Digits(integer = 12, fraction = 3) BigDecimal qty, LocalDate expiresOn, @Size(max = 300) String note) {}
    public record UseInput(@NotNull Long unitId, @Positive @Digits(integer = 12, fraction = 3) BigDecimal qty, @NotNull @Pattern(regexp = "SALE|TICKET|OTHER") String kind, Long refId, @Size(max = 300) String note) {}
    /** Belgedeki izlenen ürün: ne kadar gerekiyor, hangileri bağlandı, stokta hangileri var. */
    public record DocLine(Long productId, String name, String mode, BigDecimal need, List<Use> used, List<Unit> available) {}
    public record Found(Unit unit, List<Use> uses) {}

    private static final String UNIT = "select u.id, u.product_id, p.name as product_name, u.code, u.expires_on, u.qty, u.left_qty, u.note, u.created_at from stock_unit u join product p on p.id = u.product_id";
    private static final String USE = """
            select x.id, x.unit_id, u.code, x.qty, x.kind, x.ref_id, x.ref_no, x.customer_id, c.title as customer, x.note, x.used_at, x.used_by
            from stock_unit_use x join stock_unit u on u.id = x.unit_id left join customer c on c.id = x.customer_id
            """;

    @GetMapping("/api/stock-units/product/{productId}")
    @Transactional(readOnly = true)
    ProductUnits product(@PathVariable Long productId) {
        features.require(Features.SERI);
        BigDecimal stockQty = jdbc.sql("select stock_qty from product where id = :p").param("p", productId).query(BigDecimal.class).optional().orElseThrow(() -> ApiException.notFound("Ürün"));
        List<Unit> units = jdbc.sql(UNIT + " where u.product_id = :p order by (u.left_qty > 0) desc, u.expires_on nulls last, u.id desc limit 1000").param("p", productId).query(Unit.class).list();
        return new ProductUnits(mode(productId), stockQty, units.stream().map(Unit::leftQty).reduce(BigDecimal.ZERO, BigDecimal::add), units,
                jdbc.sql(USE + " where u.product_id = :p order by x.id desc limit 300").param("p", productId).query(Use.class).list());
    }

    private String mode(Long productId) {
        return jdbc.sql("select mode from product_tracking where product_id = :p").param("p", productId).query(String.class).optional().orElse(null);
    }

    /** Ürünün izleme şekli: seri (her biri tek adet), parti (adetli, son kullanma tarihli) ya da izlenmez (boş). */
    @PutMapping("/api/stock-units/product/{productId}/mode")
    ProductUnits setMode(@PathVariable Long productId, @Valid @RequestBody Mode in) {
        features.require(Features.SERI);
        if (in.mode() == null) jdbc.sql("delete from product_tracking where product_id = :p").param("p", productId).update();
        else jdbc.sql("insert into product_tracking (product_id, mode) values (:p, :m) on conflict (product_id) do update set mode = excluded.mode").param("p", productId).param("m", in.mode()).update();
        return product(productId);
    }

    /** Stoktaki seri ya da partiyi kaydeder. Seride her satır bir seri numarasıdır (her biri 1 adet); partide numara, adet ve son kullanma tarihi yazılır. */
    @PostMapping("/api/stock-units/product/{productId}")
    ProductUnits add(@PathVariable Long productId, @Valid @RequestBody Add in) {
        features.require(Features.SERI);
        String mode = mode(productId);
        if (mode == null) throw ApiException.rule("Önce ürünün seriyle mi partiyle mi izleneceğini seçin");
        Set<String> codes = new LinkedHashSet<>();
        if (mode.equals("SERIAL")) {
            if (in.codes() != null) for (String c : in.codes().split("[\\r\\n,;]+")) if (!c.isBlank()) codes.add(c.trim());
            if (in.code() != null && !in.code().isBlank()) codes.add(in.code().trim());
            if (codes.isEmpty()) throw ApiException.rule("En az bir seri numarası yazın");
        } else {
            if (in.code() == null || in.code().isBlank()) throw ApiException.rule("Parti numarasını yazın");
            if (in.qty() == null) throw ApiException.rule("Partinin adedini yazın");
            codes.add(in.code().trim());
        }
        for (String code : codes) {
            if (code.length() > 80) throw ApiException.rule("Numara 80 harften uzun olamaz: " + code.substring(0, 20) + "…");
            if (jdbc.sql("select count(*) from stock_unit where product_id = :p and lower(code) = lower(:c)").param("p", productId).param("c", code).query(Long.class).single() > 0)
                throw ApiException.rule(code + " zaten kayıtlı");
            BigDecimal qty = mode.equals("SERIAL") ? BigDecimal.ONE : in.qty();
            jdbc.sql("insert into stock_unit (product_id, code, expires_on, qty, left_qty, note, created_by) values (:p, :c, :e, :q, :q, :n, :u)").param("p", productId).param("c", code)
                    .param("e", mode.equals("LOT") ? in.expiresOn() : null, Types.DATE).param("q", qty).param("n", in.note() == null || in.note().isBlank() ? null : in.note().trim(), Types.VARCHAR)
                    .param("u", currentUser.get().getFullName()).update();
        }
        return product(productId);
    }

    /** Yanlış girilen kayıt silinir; bir belgeye bağlanmış olan silinmez. */
    @DeleteMapping("/api/stock-units/{id}")
    void remove(@PathVariable Long id) {
        features.require(Features.SERI);
        if (jdbc.sql("select count(*) from stock_unit_use where unit_id = :i").param("i", id).query(Long.class).single() > 0) throw ApiException.rule("Bu kayıt bir satışa ya da servise bağlanmış, silinemez. Önce bağı kaldırın");
        if (jdbc.sql("delete from stock_unit where id = :i").param("i", id).update() == 0) throw ApiException.notFound("Kayıt");
    }

    /** Son kullanma tarihi yaklaşan ya da geçmiş, stokta kalan partiler. */
    @GetMapping("/api/stock-units/expiring")
    @Transactional(readOnly = true)
    List<Unit> expiring(@RequestParam(defaultValue = "30") int days) {
        features.require(Features.SERI);
        return jdbc.sql(UNIT + " where u.left_qty > 0 and u.expires_on <= current_date + :d order by u.expires_on limit 300").param("d", days).query(Unit.class).list();
    }

    /** Seri ya da parti numarasından bulur: hangi ürün, stokta mı, kime gitti. */
    @GetMapping("/api/unit-uses/find")
    @Transactional(readOnly = true)
    List<Found> find(@RequestParam String q) {
        allowed();
        if (q.isBlank()) return List.of();
        List<Found> out = new ArrayList<>();
        for (Unit u : jdbc.sql(UNIT + " where u.search like '%' || tr_norm(:q) || '%' order by (u.search = tr_norm(:q)) desc, u.id desc limit 20").param("q", q.trim()).query(Unit.class).list())
            out.add(new Found(u, jdbc.sql(USE + " where x.unit_id = :u order by x.id desc").param("u", u.id()).query(Use.class).list()));
        return out;
    }

    /** Belgenin (satış ya da servis kaydı) izlenen ürünleri: gereken adet, bağlananlar ve stokta seçilebilecekler. */
    @GetMapping("/api/unit-uses/doc")
    @Transactional(readOnly = true)
    List<DocLine> doc(@RequestParam String kind, @RequestParam Long refId) {
        allowed();
        String lines = kind.equals("SALE") ? "select l.product_id, sum(l.qty) as need from sale_order_line l where l.order_id = :r and l.product_id is not null group by l.product_id"
                : "select l.product_id, sum(l.qty) as need from ticket_part l where l.ticket_id = :r group by l.product_id";
        if (kind.equals("TICKET") && !modules.has(Modules.SERVIS)) return List.of();
        List<Use> used = jdbc.sql(USE + " where x.kind = :k and x.ref_id = :r order by x.id").param("k", kind).param("r", refId).query(Use.class).list();
        List<DocLine> out = new ArrayList<>();
        jdbc.sql("select n.product_id, p.name, t.mode, n.need from (" + lines + ") n join product p on p.id = n.product_id join product_tracking t on t.product_id = n.product_id order by p.name").param("r", refId)
                .query((rs, i) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4)}).list().forEach(x -> {
                    Set<Long> ids = new LinkedHashSet<>(jdbc.sql("select id from stock_unit where product_id = :p").param("p", x[0]).query(Long.class).list());
                    out.add(new DocLine((Long) x[0], (String) x[1], (String) x[2], (BigDecimal) x[3], used.stream().filter(u -> ids.contains(u.unitId())).toList(),
                            jdbc.sql(UNIT + " where u.product_id = :p and u.left_qty > 0 order by u.expires_on nulls last, u.id limit 300").param("p", x[0]).query(Unit.class).list()));
                });
        return out;
    }

    /** Seriyi ya da partiden bir miktarı belgeye bağlar: stokta kalanı düşer, kime gittiği belgeden alınır. */
    @PostMapping("/api/unit-uses")
    Use use(@Valid @RequestBody UseInput in) {
        allowed();
        var u = jdbc.sql("select left_qty, product_id from stock_unit where id = :i for update").param("i", in.unitId()).query((rs, n) -> new Object[] {rs.getBigDecimal(1), rs.getLong(2)}).optional().orElseThrow(() -> ApiException.notFound("Kayıt"));
        BigDecimal qty = in.qty() == null ? BigDecimal.ONE : in.qty();
        if (((BigDecimal) u[0]).compareTo(qty) < 0) throw ApiException.rule("Bu kayıttan stokta " + ((BigDecimal) u[0]).stripTrailingZeros().toPlainString() + " kaldı");
        String refNo = null;
        Long customer = null;
        if (!in.kind().equals("OTHER")) {
            if (in.refId() == null) throw ApiException.rule("Belge seçilmeli");
            if (in.kind().equals("TICKET") && !modules.has(Modules.SERVIS)) throw ApiException.notFound("Servis kaydı");
            var doc = jdbc.sql("select no, customer_id from " + (in.kind().equals("SALE") ? "sale_order" : "ticket") + " where id = :r").param("r", in.refId()).query((rs, n) -> new Object[] {rs.getString(1), rs.getLong(2)}).optional()
                    .orElseThrow(() -> ApiException.notFound("Belge"));
            refNo = (String) doc[0];
            customer = (Long) doc[1];
        } else if (in.note() == null || in.note().isBlank()) throw ApiException.rule("Nereye gittiğini yazın");
        jdbc.sql("update stock_unit set left_qty = left_qty - :q where id = :i").param("q", qty).param("i", in.unitId()).update();
        Long id = jdbc.sql("insert into stock_unit_use (unit_id, qty, kind, ref_id, ref_no, customer_id, note, used_by) values (:u, :q, :k, :r, :no, :c, :n, :by) returning id").param("u", in.unitId()).param("q", qty).param("k", in.kind())
                .param("r", in.refId(), Types.BIGINT).param("no", refNo, Types.VARCHAR).param("c", customer, Types.BIGINT).param("n", in.note() == null || in.note().isBlank() ? null : in.note().trim(), Types.VARCHAR)
                .param("by", currentUser.get().getFullName()).query(Long.class).single();
        return jdbc.sql(USE + " where x.id = :i").param("i", id).query(Use.class).single();
    }

    /** Bağı kaldırır: seri ya da miktar yeniden stokta görünür. */
    @DeleteMapping("/api/unit-uses/{id}")
    void undo(@PathVariable Long id) {
        allowed();
        var x = jdbc.sql("select unit_id, qty from stock_unit_use where id = :i").param("i", id).query((rs, n) -> new Object[] {rs.getLong(1), rs.getBigDecimal(2)}).optional().orElseThrow(() -> ApiException.notFound("Kayıt"));
        jdbc.sql("update stock_unit set left_qty = left_qty + :q where id = :u").param("q", x[1]).param("u", x[0]).update();
        jdbc.sql("delete from stock_unit_use where id = :i").param("i", id).update();
    }

    /** Seri bağlamak stok, satış ya da servis yetkisinden biriyle yapılır (seriyi satan ya da takan kişi bağlar). */
    private void allowed() {
        features.require(Features.SERI);
        if (!access.writes(Access.STOK) && !access.writes(Access.SATIS) && !access.writes(Access.SERVIS)) throw ApiException.forbidden();
    }
}
