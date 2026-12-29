package com.derli.stock;

import com.derli.common.ApiException;
import com.derli.common.BranchScope;
import com.derli.security.Access;
import com.derli.settings.Features;
import com.derli.settings.Modules;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Depo işleri: depocunun güne bakacağı tek ekranın verisi. Kendi kaydı yoktur, stok yazmaz: bekleyen mal kabulü satınalma siparişlerinden,
 * bekleyen sevki satışlardan ve irsaliyelerden, hareketsiz stoğu stok hareketlerinden okur. Mal kabulünde stoğa girişi alış faturası,
 * sevkte teslimi irsaliye yazar (kurgu değişmedi); bu sınıf yalnızca barkodla sayıp doğrulamak için gereken listeleri verir.
 * Köprüdür: sipariş bilgisi yalnızca Satınalma açıkken ve kullanıcı onu görebiliyorken, sevk bilgisi yalnızca sevk özelliği açıkken gelir.
 */
@RestController
@RequestMapping("/api/warehouse")
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WarehouseController {
    private final JdbcClient jdbc;
    private final Access access;
    private final Modules modules;
    private final Features features;

    public record Inbound(Long id, String no, String supplierTitle, LocalDate expectedOn, long lines, BigDecimal leftQty, boolean late) {}
    public record Outbound(Long id, String no, String customerTitle, LocalDate orderDate, long lines, BigDecimal leftQty, boolean ready) {}
    /** purchasing / shipping: o bölüm bu kullanıcıya açık mı (kapalıysa liste boş gelir ve ekranda kutusu çıkmaz). */
    public record Board(List<Inbound> inbound, List<Outbound> outbound, long low, long idle, long movesIn, long movesOut, boolean purchasing, boolean shipping) {}
    public record ReceiveLine(Long lineId, Long productId, String sku, String name, String unit, BigDecimal qty, BigDecimal received, BigDecimal left, String shelf) {}
    public record Receiving(Long orderId, String no, String supplierTitle, String status, List<ReceiveLine> lines) {}
    public record PickPart(Long saleId, String saleNo, String customerTitle, Long lineId, BigDecimal qty) {}
    public record PickLine(Long productId, String sku, String name, String unit, String shelf, BigDecimal qty, BigDecimal stock, List<PickPart> parts) {}
    public record Idle(Long id, String sku, String name, String unit, BigDecimal stockQty, BigDecimal value, LocalDate lastOut, Integer days) {}

    private boolean purchasing() {
        return modules.has(Modules.SATINALMA) && access.can(Access.SATINALMA);
    }

    private boolean shipping() {
        return features.has(Features.SEVK) && modules.has(Modules.SATIS) && access.can(Access.SATIS);
    }

    /**
     * Sevk bekleyen satır: stoğu tutulan ürünün, kesilmiş irsaliyelerle teslim edilmemiş kalanı. Satış noktası satışı (elden teslim) ve başka bir
     * uygulamanın açtığı satış (servis, abonelik, kiralama) sevk beklemez; yalnızca son 90 günün onaylı ve tamamlanmış satışlarına bakılır.
     */
    private static final String LEFT = """
            select l.id as line_id, l.order_id, l.product_id, l.qty - coalesce((select sum(dl.qty) from delivery_line dl join delivery d on d.id = dl.delivery_id where dl.sale_line_id = l.id and d.status = 'ISSUED'), 0) as left_qty
            from sale_order_line l join sale_order o on o.id = l.order_id join product p on p.id = l.product_id
            where o.status in ('CONFIRMED','DONE') and o.source_kind is null and o.order_date >= current_date - 90 and p.tracked
              and not exists (select 1 from pos_sale ps where ps.sale_id = o.id)
            """;

    @GetMapping("/board")
    Board board() {
        boolean all = BranchScope.all();
        List<Long> branches = all ? List.of(-1L) : BranchScope.ids();
        List<Inbound> in = !purchasing() ? List.of() : jdbc.sql("""
                select o.id, o.no, s.title as supplier_title, o.expected_on, count(*) filter (where l.qty > l.received_qty) as lines, coalesce(sum(greatest(l.qty - l.received_qty, 0)), 0) as left_qty, coalesce(o.expected_on < current_date, false) as late
                from purchase_order o join supplier s on s.id = o.supplier_id join purchase_order_line l on l.order_id = o.id
                where o.status in ('SENT','PARTIAL') and (:all or o.branch_id in (:branches)) group by o.id, o.no, s.title, o.expected_on order by o.expected_on nulls last, o.id limit 100
                """).param("all", all).param("branches", branches).query(Inbound.class).list();
        List<Outbound> out = !shipping() ? List.of() : jdbc.sql("""
                select o.id, o.no, c.title as customer_title, o.order_date, count(*) as lines, sum(x.left_qty) as left_qty, bool_and(p.stock_qty >= x.left_qty) as ready
                from (%s) x join sale_order o on o.id = x.order_id join customer c on c.id = o.customer_id join product p on p.id = x.product_id
                where x.left_qty > 0 and (:all or o.branch_id in (:branches)) group by o.id, o.no, c.title, o.order_date order by o.order_date, o.id limit 100
                """.formatted(LEFT)).param("all", all).param("branches", branches).query(Outbound.class).list();
        long low = jdbc.sql("select count(*) from product where active and tracked and min_stock is not null and stock_qty <= min_stock").query(Long.class).single();
        Object[] moves = jdbc.sql("select count(*) filter (where qty > 0), count(*) filter (where qty < 0) from stock_move where created_at >= current_date and (:all or branch_id in (:branches))").param("all", all).param("branches", branches)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2)}).single();
        return new Board(in, out, low, idleCount(90), (Long) moves[0], (Long) moves[1], purchasing(), shipping());
    }

    private static final String IDLE = """
            from product p left join lateral (select max(m.created_at) as at from stock_move m where m.product_id = p.id and m.qty < 0) o on true
            where p.active and p.tracked and p.stock_qty > 0 and (o.at is null or o.at < current_date - make_interval(days => :days))
              and not exists (select 1 from stock_move m where m.product_id = p.id and m.qty > 0 and m.created_at >= current_date - make_interval(days => :days) and o.at is null)
            """;

    private long idleCount(int days) {
        return jdbc.sql("select count(*) " + IDLE).param("days", days).query(Long.class).single();
    }

    /** Hareketsiz stok: stokta duran ama verilen günden beri hiç çıkışı olmayan ürünler (bu sürede ilk kez giren ürün sayılmaz). En çok 500 satır, değeri büyük olan önce. */
    @GetMapping("/idle")
    List<Idle> idle(@RequestParam(defaultValue = "90") @Min(7) @Max(3650) int days) {
        boolean cost = access.has("stok.maliyet");
        return jdbc.sql("select p.id, p.sku, p.name, p.unit, p.stock_qty, round(p.stock_qty * p.avg_cost, 2), cast(o.at as date), case when o.at is null then null else cast(current_date - cast(o.at as date) as int) end "
                        + IDLE + " order by p.stock_qty * p.avg_cost desc, p.id limit 500").param("days", days)
                .query((rs, n) -> new Idle(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBigDecimal(5), cost ? rs.getBigDecimal(6) : null, rs.getObject(7, LocalDate.class), (Integer) rs.getObject(8))).list();
    }

    /** Barkodla mal kabulü: siparişin bekleyen satırları. Sayım ekranda yapılır; stoğa girişi buradan açılan alış faturası yazar. */
    @GetMapping("/receiving/{orderId}")
    Receiving receiving(@PathVariable Long orderId) {
        if (!purchasing()) throw ApiException.forbidden();
        Object[] o = jdbc.sql("select o.no, s.title, o.status, o.branch_id from purchase_order o join supplier s on s.id = o.supplier_id where o.id = :id").param("id", orderId)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getObject(4)}).optional().orElseThrow(() -> ApiException.notFound("Sipariş"));
        BranchScope.guard(o[3] == null ? null : ((Number) o[3]).longValue());
        List<ReceiveLine> lines = jdbc.sql("""
                select l.id as line_id, l.product_id, p.sku, coalesce(p.name, l.description) as name, l.unit, l.qty, l.received_qty as received, greatest(l.qty - l.received_qty, 0) as left, p.shelf
                from purchase_order_line l left join product p on p.id = l.product_id where l.order_id = :id order by l.id
                """).param("id", orderId).query(ReceiveLine.class).list();
        return new Receiving(orderId, (String) o[0], (String) o[1], (String) o[2], lines);
    }

    /** Toplama listesi: seçilen satışların bekleyen ürünleri tek listede, raf sırasıyla; her satırda hangi satışa kaç adet gideceği. */
    @GetMapping("/picking")
    List<PickLine> picking(@RequestParam List<Long> ids) {
        if (!shipping()) throw ApiException.forbidden();
        if (ids.isEmpty() || ids.size() > 50) throw ApiException.rule("Bir seferde en çok 50 satış toplanır");
        Map<Long, List<PickPart>> parts = new LinkedHashMap<>();
        jdbc.sql("""
                select x.product_id, o.id, o.no, c.title, x.line_id, x.left_qty from (%s) x join sale_order o on o.id = x.order_id join customer c on c.id = o.customer_id
                where x.left_qty > 0 and o.id in (:ids) order by o.id, x.line_id
                """.formatted(LEFT)).param("ids", ids).query((rs, n) -> parts.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new PickPart(rs.getLong(2), rs.getString(3), rs.getString(4), rs.getLong(5), rs.getBigDecimal(6)))).list();
        if (parts.isEmpty()) return List.of();
        return jdbc.sql("select id, sku, name, unit, shelf, stock_qty from product where id in (:p) order by tr_norm(coalesce(shelf, 'zzz')), tr_norm(name)").param("p", parts.keySet())
                .query((rs, n) -> new PickLine(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        parts.get(rs.getLong(1)).stream().map(PickPart::qty).reduce(BigDecimal.ZERO, BigDecimal::add), rs.getBigDecimal(6), parts.get(rs.getLong(1)))).list();
    }
}
