package com.derli.sale;

import com.derli.common.ApiException;
import com.derli.settings.Features;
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
 * Fiyat listeleri (Satış uygulamasının özelliği; Odoo'daki fiyat listesinin sade hali). Liste müşteriye bağlanır. Kural bir ürüne, bir ürün türüne
 * ya da bütün ürünlere uygulanır; en az adet ve tarih aralığı taşıyabilir; ya sabit fiyat ya da ürünün liste fiyatından yüzde indirim verir.
 * Hangi kural geçerli: önce ürüne özel, sonra türe, sonra genel; aynı düzeyde en büyük "en az adet"i tutan. Satış formu fiyatı buradan önerir,
 * kullanıcı satırda değiştirebilir; kaydedilen satışın fiyatı sonradan liste değişse de değişmez.
 */
@RestController
@RequestMapping("/api/price-lists")
@RequiredArgsConstructor
@Transactional
public class PriceListController {
    private final JdbcClient jdbc;
    private final Features features;

    public record ItemInput(Long productId, Long typeId, @NotNull @PositiveOrZero @Digits(integer = 12, fraction = 3) BigDecimal minQty,
                            @PositiveOrZero @Digits(integer = 11, fraction = 4) BigDecimal fixedPrice, @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal discountPct,
                            LocalDate fromDay, LocalDate toDay) {}
    public record Input(@NotBlank @Size(max = 120) String name, @Size(max = 300) String note, boolean active, @NotNull @Size(max = 500) List<@Valid ItemInput> items) {}
    public record Item(Long id, Long productId, String productName, Long typeId, String typeName, BigDecimal minQty, BigDecimal fixedPrice, BigDecimal discountPct, LocalDate fromDay, LocalDate toDay) {}
    public record PriceList(Long id, String name, String note, boolean active, long customers, long items) {}
    public record Detail(PriceList list, List<Item> items) {}
    /** Müşterinin listesindeki bugün geçerli kurallar; satış formu adede göre fiyatı bunlardan seçer. */
    public record Prices(Long listId, String listName, List<Item> items) {}

    private static final String SELECT = """
            select l.id, l.name, l.note, l.active, (select count(*) from customer c where c.price_list_id = l.id) as customers,
                   (select count(*) from price_list_item i where i.list_id = l.id) as items from price_list l
            """;
    private static final String ITEMS = """
            select i.id, i.product_id, p.name as product_name, i.type_id, d.name as type_name, i.min_qty, i.fixed_price, i.discount_pct, i.from_day, i.to_day
            from price_list_item i left join product p on p.id = i.product_id left join definition d on d.id = i.type_id
            """;

    @GetMapping
    @Transactional(readOnly = true)
    List<PriceList> list() {
        features.require(Features.FIYAT_LISTESI);
        return jdbc.sql(SELECT + " order by l.active desc, l.name").query(PriceList.class).list();
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    Detail get(@PathVariable Long id) {
        features.require(Features.FIYAT_LISTESI);
        PriceList l = jdbc.sql(SELECT + " where l.id = :id").param("id", id).query(PriceList.class).optional().orElseThrow(() -> ApiException.notFound("Fiyat listesi"));
        return new Detail(l, jdbc.sql(ITEMS + " where i.list_id = :id order by p.name nulls last, d.name nulls last, i.min_qty").param("id", id).query(Item.class).list());
    }

    /** Özellik kapalıysa ya da müşterinin listesi yoksa boş döner; satış formu o zaman ürünün kendi fiyatını kullanır. */
    @GetMapping("/prices")
    @Transactional(readOnly = true)
    Prices prices(@RequestParam Long customerId) {
        if (!features.has(Features.FIYAT_LISTESI)) return new Prices(null, null, List.of());
        var l = jdbc.sql("select l.id, l.name from price_list l join customer c on c.price_list_id = l.id where c.id = :c and l.active").param("c", customerId)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).optional();
        if (l.isEmpty()) return new Prices(null, null, List.of());
        return new Prices((Long) l.get()[0], (String) l.get()[1], jdbc.sql(ITEMS + " where i.list_id = :id and (i.from_day is null or i.from_day <= current_date) and (i.to_day is null or i.to_day >= current_date)")
                .param("id", l.get()[0]).query(Item.class).list());
    }

    /** Müşteriye fiyat listesi bağlar; listId boşsa bağı kaldırır. */
    @PutMapping("/customer/{customerId}")
    Prices assign(@PathVariable Long customerId, @RequestParam(required = false) Long listId) {
        features.require(Features.FIYAT_LISTESI);
        if (listId != null) get(listId);
        if (jdbc.sql("update customer set price_list_id = :l where id = :c").param("l", listId, Types.BIGINT).param("c", customerId).update() == 0) throw ApiException.notFound("Müşteri");
        return prices(customerId);
    }

    @PostMapping
    Detail create(@Valid @RequestBody Input in) {
        features.require(Features.FIYAT_LISTESI);
        Long id = jdbc.sql("insert into price_list (name, note, active) values (:n, :o, :a) returning id").param("n", in.name().trim()).param("o", blank(in.note()), Types.VARCHAR).param("a", in.active()).query(Long.class).single();
        items(id, in.items());
        return get(id);
    }

    @PutMapping("/{id}")
    Detail update(@PathVariable Long id, @Valid @RequestBody Input in) {
        get(id);
        jdbc.sql("update price_list set name = :n, note = :o, active = :a where id = :id").param("n", in.name().trim()).param("o", blank(in.note()), Types.VARCHAR).param("a", in.active()).param("id", id).update();
        jdbc.sql("delete from price_list_item where list_id = :id").param("id", id).update();
        items(id, in.items());
        return get(id);
    }

    /** Müşteriye bağlı liste silinmez, pasife alınır. */
    @DeleteMapping("/{id}")
    void delete(@PathVariable Long id) {
        if (get(id).list().customers() > 0) throw ApiException.rule("Bu liste müşterilere bağlı. Silmek yerine pasife alın");
        jdbc.sql("delete from price_list where id = :id").param("id", id).update();
    }

    private void items(Long id, List<ItemInput> items) {
        for (ItemInput i : items) {
            if ((i.fixedPrice() == null) == (i.discountPct() == null)) throw ApiException.rule("Her kuralda ya sabit fiyat ya da indirim oranı yazılmalı");
            if (i.productId() != null && i.typeId() != null) throw ApiException.rule("Kural ya bir ürüne ya da bir ürün türüne uygulanır");
            if (i.fromDay() != null && i.toDay() != null && i.toDay().isBefore(i.fromDay())) throw ApiException.rule("Bitiş tarihi başlangıçtan önce olamaz");
            jdbc.sql("insert into price_list_item (list_id, product_id, type_id, min_qty, fixed_price, discount_pct, from_day, to_day) values (:l, :p, :t, :m, :f, :d, :fd, :td)").param("l", id)
                    .param("p", i.productId(), Types.BIGINT).param("t", i.typeId(), Types.BIGINT).param("m", i.minQty()).param("f", i.fixedPrice(), Types.NUMERIC).param("d", i.discountPct(), Types.NUMERIC)
                    .param("fd", i.fromDay(), Types.DATE).param("td", i.toDay(), Types.DATE).update();
        }
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
