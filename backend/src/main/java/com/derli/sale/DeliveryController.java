package com.derli.sale;

import com.derli.common.ApiException;
import com.derli.common.DocumentNumbers;
import com.derli.security.CurrentUser;
import com.derli.settings.Features;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Sevk irsaliyesi (Stok uygulamasının özelliği; Odoo'daki teslimat emrinin sade hali): satışın bir kısmı ya da tamamı teslim edilir.
 * Satır başına teslim edilen adet siparişi aşamaz; satış "teslim edilmedi / kısmen / tamamı" olarak izlenir. Stok satış onaylanırken düşmeye
 * devam eder (stok kuralı değişmedi); irsaliye neyin ne zaman, hangi adrese ve kimle gittiğinin belgesidir. İrsaliye silinmez, iptal edilir.
 */
@RestController
@RequestMapping("/api/sales")
@RequiredArgsConstructor
@Transactional
public class DeliveryController {
    private final JdbcClient jdbc;
    private final SaleService sales;
    private final DocumentNumbers numbers;
    private final CurrentUser currentUser;
    private final Features features;
    private final com.derli.collab.Activity activity;

    public record LineInput(@NotNull Long lineId, @NotNull @Positive @Digits(integer = 12, fraction = 3) BigDecimal qty) {}
    public record Input(@NotNull @PastOrPresent LocalDate date, @Size(max = 500) String address, @Size(max = 120) String carrier, @Size(max = 500) String note, @NotEmpty @Size(max = 300) List<@Valid LineInput> lines) {}
    /** left: bu satırdan henüz teslim edilmemiş adet. */
    public record Pending(Long lineId, String description, BigDecimal qty, String unit, BigDecimal delivered, BigDecimal left, String shelf) {}
    public record Line(String description, BigDecimal qty, String unit) {}
    public record Delivery(Long id, String no, LocalDate date, String address, String carrier, String note, String status, String createdBy, List<Line> lines) {}
    /** state: NONE hiç teslim edilmedi, PARTIAL kısmen, FULL tamamı. */
    public record View(String state, List<Pending> lines, List<Delivery> deliveries) {}

    @GetMapping("/{id}/deliveries")
    @Transactional(readOnly = true)
    View view(@PathVariable long id) {
        features.require(Features.SEVK);
        sales.get(id);
        List<Pending> lines = jdbc.sql("""
                select x.line_id, x.description, x.qty, x.unit, x.delivered, x.qty - x.delivered as left, x.shelf from (
                  select l.id as line_id, l.description, l.qty, l.unit, (select p.shelf from product p where p.id = l.product_id) as shelf,
                         coalesce((select sum(dl.qty) from delivery_line dl join delivery d on d.id = dl.delivery_id where dl.sale_line_id = l.id and d.status = 'ISSUED'), 0) as delivered
                  from sale_order_line l where l.order_id = :i) x order by x.line_id
                """).param("i", id).query(Pending.class).list();
        List<Delivery> list = new ArrayList<>();
        jdbc.sql("select id, no, delivery_date, address, carrier, note, status, created_by from delivery where sale_id = :i order by id desc").param("i", id).query((rs, n) ->
                list.add(new Delivery(rs.getLong(1), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8),
                        jdbc.sql("select description, qty, unit from delivery_line where delivery_id = :d order by id").param("d", rs.getLong(1)).query(Line.class).list()))).list();
        boolean any = lines.stream().anyMatch(l -> l.delivered().signum() > 0), all = !lines.isEmpty() && lines.stream().allMatch(l -> l.left().signum() <= 0);
        return new View(all ? "FULL" : any ? "PARTIAL" : "NONE", lines, list);
    }

    @PostMapping("/{id}/deliveries")
    View create(@PathVariable long id, @Valid @RequestBody Input in) {
        SaleService.Sale s = sales.get(id).sale();
        if (s.status().equals("QUOTE") || s.status().equals("CANCELLED")) throw ApiException.rule("Teklif ve iptal edilmiş satış için irsaliye kesilmez");
        List<Pending> pending = view(id).lines();
        Long did = jdbc.sql("insert into delivery (no, sale_id, delivery_date, address, carrier, note, created_by) values (:no, :s, :d, :a, :c, :n, :by) returning id").param("no", numbers.next("IRS")).param("s", id)
                .param("d", in.date()).param("a", blank(in.address()), Types.VARCHAR).param("c", blank(in.carrier()), Types.VARCHAR).param("n", blank(in.note()), Types.VARCHAR)
                .param("by", currentUser.get().getFullName()).query(Long.class).single();
        for (LineInput l : in.lines()) {
            Pending p = pending.stream().filter(x -> x.lineId().equals(l.lineId())).findFirst().orElseThrow(() -> ApiException.rule("Satır bu satışa ait değil"));
            if (l.qty().compareTo(p.left()) > 0) throw ApiException.rule(p.description() + " için en çok " + p.left().stripTrailingZeros().toPlainString() + " " + p.unit() + " teslim edilebilir");
            jdbc.sql("insert into delivery_line (delivery_id, sale_line_id, description, qty, unit) values (:d, :l, :t, :q, :u)").param("d", did).param("l", l.lineId()).param("t", p.description()).param("q", l.qty()).param("u", p.unit()).update();
        }
        View after = view(id);
        activity.flow("SALE", id, "İrsaliye kesildi: " + after.deliveries().get(0).no() + (after.state().equals("FULL") ? ", satışın tamamı teslim edildi" : ", kısmi teslim"));
        return after;
    }

    @PostMapping("/deliveries/{deliveryId}/cancel")
    View cancel(@PathVariable long deliveryId) {
        features.require(Features.SEVK);
        var d = jdbc.sql("select sale_id, no from delivery where id = :d and status = 'ISSUED'").param("d", deliveryId).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).optional()
                .orElseThrow(() -> ApiException.rule("İrsaliye bulunamadı ya da zaten iptal edilmiş"));
        jdbc.sql("update delivery set status = 'CANCELLED' where id = :d").param("d", deliveryId).update();
        activity.flow("SALE", (Long) d[0], "İrsaliye iptal edildi: " + d[1]);
        return view((Long) d[0]);
    }

    public record Shelf(@Size(max = 60) String shelf) {}

    /** Ürünün depodaki raf yeri; irsaliye hazırlanırken satırın yanında görünür. */
    @PutMapping("/shelf/{productId}")
    Shelf shelf(@PathVariable long productId, @Valid @RequestBody Shelf in) {
        features.require(Features.SEVK);
        if (jdbc.sql("update product set shelf = :s where id = :p").param("s", blank(in.shelf()), Types.VARCHAR).param("p", productId).update() == 0) throw ApiException.notFound("Ürün");
        return new Shelf(blank(in.shelf()));
    }

    @GetMapping("/shelf/{productId}")
    @Transactional(readOnly = true)
    Shelf shelfOf(@PathVariable long productId) {
        return new Shelf(jdbc.sql("select shelf from product where id = :p").param("p", productId).query(String.class).optional().orElse(null));
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
