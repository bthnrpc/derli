package com.derli.stock;

import com.derli.common.ApiException;
import com.derli.settings.Definitions;
import com.derli.settings.SettingsController;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/products")
@RequiredArgsConstructor
@Transactional
public class ProductController {
    private final ProductRepository products;
    private final StockMoveRepository moves;
    private final StockService stock;
    private final SettingsController settings;
    private final Definitions definitions;
    private final com.derli.security.Access access;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    public record ProductInput(@NotBlank @Size(max = 60) String sku, @NotBlank @Size(max = 200) String name,
                               @NotNull Long typeId, @NotBlank @Size(max = 20) String unit,
                               @NotNull @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal salePrice,
                               @Min(0) @Max(100) int vatRate,
                               @PositiveOrZero @Digits(integer = 12, fraction = 3) BigDecimal minStock,
                               @NotNull @PositiveOrZero @Digits(integer = 12, fraction = 3) BigDecimal maxStock, @Size(max = 40) String accountingCode, boolean active, Boolean tracked) {}

    public record ProductDto(Long id, String sku, String name, Long typeId, String unit, BigDecimal salePrice,
                             int vatRate, BigDecimal stockQty, BigDecimal avgCost, BigDecimal minStock, BigDecimal maxStock,
                             boolean active, BigDecimal warnAt, boolean low, String accountingCode, BigDecimal hereQty, boolean tracked) {
        /** hereQty: şube seçiliyken seçili şubelerdeki miktar; seçim yokken boş. stockQty her zaman şirket toplamıdır. */
        /** "Maliyeti görür" izni olmayana maliyet gönderilmez. */
        public ProductDto costFor(boolean sees) {
            return sees ? this : new ProductDto(id, sku, name, typeId, unit, salePrice, vatRate, stockQty, null, minStock, maxStock, active, warnAt, low, accountingCode, hereQty, tracked);
        }

        ProductDto here(BigDecimal q) {
            return new ProductDto(id, sku, name, typeId, unit, salePrice, vatRate, stockQty, avgCost, minStock, maxStock, active, warnAt, low, accountingCode, q, tracked);
        }

        static ProductDto of(Product p, BigDecimal defaultWarn) {
            BigDecimal warn = p.getMinStock() != null ? p.getMinStock() : defaultWarn;
            return new ProductDto(p.getId(), p.getSku(), p.getName(), p.getTypeId(), p.getUnit(), p.getSalePrice(),
                    p.getVatRate(), p.getStockQty(), p.getAvgCost(), p.getMinStock(), p.getMaxStock(), p.isActive(), warn,
                    p.isTracked() && warn.signum() > 0 && p.getStockQty().compareTo(warn) <= 0, p.getAccountingCode(), null, p.isTracked());
        }
    }

    public record ReceiveInput(@NotNull @Positive @Digits(integer = 12, fraction = 3) BigDecimal qty,
                               @NotNull @PositiveOrZero @Digits(integer = 11, fraction = 4) BigDecimal unitCost,
                               @Size(max = 500) String note) {}

    public record CountInput(@NotNull @PositiveOrZero @Digits(integer = 12, fraction = 3) BigDecimal counted,
                             @NotBlank @Size(max = 500) String note) {}

    public record MoveDto(Long id, StockMove.Type type, BigDecimal qty, BigDecimal unitCost, BigDecimal balanceAfter,
                          String reference, String note, Instant createdAt, String createdBy) {}

    @GetMapping
    List<ProductDto> list(@RequestParam(defaultValue = "") String q) {
        BigDecimal warn = settings.get().lowStockDefault();
        if (com.derli.common.BranchScope.all()) return products.search(q.trim()).stream().map(p -> ProductDto.of(p, warn).costFor(access.has("stok.maliyet"))).toList();
        java.util.Map<Long, BigDecimal> here = new java.util.HashMap<>();
        jdbc.sql("select product_id, sum(qty) from branch_stock where branch_id in (:b) group by product_id").param("b", com.derli.common.BranchScope.ids()).query((rs, n) -> here.put(rs.getLong(1), rs.getBigDecimal(2))).list();
        return products.search(q.trim()).stream().map(p -> ProductDto.of(p, warn).here(here.getOrDefault(p.getId(), BigDecimal.ZERO)).costFor(access.has("stok.maliyet"))).toList();
    }

    @GetMapping("/{id}")
    ProductDto get(@PathVariable Long id) {
        return dto(find(id));
    }

    @PostMapping
    ProductDto create(@Valid @RequestBody ProductInput in) {
        return save(new Product(), in);
    }

    @PutMapping("/{id}")
    ProductDto update(@PathVariable Long id, @Valid @RequestBody ProductInput in) {
        return save(find(id), in);
    }

    @PostMapping("/{id}/receive")
    ProductDto receive(@PathVariable Long id, @Valid @RequestBody ReceiveInput in) {
        stock.receive(id, in.qty(), in.unitCost(), in.note());
        return dto(find(id));
    }

    @PostMapping("/{id}/count")
    ProductDto count(@PathVariable Long id, @Valid @RequestBody CountInput in) {
        stock.count(id, in.counted(), in.note());
        return dto(find(id));
    }

    public record BranchQty(Long branchId, String name, BigDecimal qty) {}
    public record TransferInput(@NotNull Long fromBranchId, @NotNull Long toBranchId, @NotNull @Positive @Digits(integer = 12, fraction = 3) BigDecimal qty, @Size(max = 500) String note) {}

    /** Ürünün açık şubelere dağılımı. */
    @GetMapping("/{id}/branches")
    List<BranchQty> branches(@PathVariable Long id) {
        return jdbc.sql("""
                select b.id as branch_id, case when (select count(*) from company) > 1 then c.name || ', ' else '' end || b.name as name, coalesce(s.qty, 0) as qty
                from branch b join company c on c.id = b.company_id left join branch_stock s on s.branch_id = b.id and s.product_id = :p
                where (b.active and c.active) or coalesce(s.qty, 0) <> 0 order by c.id, b.id
                """).param("p", id).query(BranchQty.class).list();
    }

    @PostMapping("/{id}/transfer")
    ProductDto transfer(@PathVariable Long id, @Valid @RequestBody TransferInput in) {
        stock.transfer(id, in.fromBranchId(), in.toBranchId(), in.qty(), in.note());
        return dto(find(id));
    }

    @GetMapping("/{id}/moves")
    List<MoveDto> moves(@PathVariable Long id) {
        return moves.findTop100ByProductIdOrderByIdDesc(id).stream().map(m -> new MoveDto(m.getId(), m.getType(),
                m.getQty(), access.has("stok.maliyet") ? m.getUnitCost() : null, m.getBalanceAfter(), m.getReference(), m.getNote(), m.getCreatedAt(),
                m.getCreatedBy())).toList();
    }

    private ProductDto dto(Product p) {
        return ProductDto.of(p, settings.get().lowStockDefault()).costFor(access.has("stok.maliyet"));
    }

    private Product find(Long id) {
        return products.findById(id).orElseThrow(() -> ApiException.notFound("Ürün"));
    }

    private ProductDto save(Product p, ProductInput in) {
        p.setSku(in.sku().trim());
        p.setName(in.name().trim());
        definitions.require(Definitions.Kind.PRODUCT_TYPE, in.typeId(), "Ürün türü");
        p.setTypeId(in.typeId());
        p.setUnit(in.unit());
        p.setSalePrice(in.salePrice());
        p.setVatRate(in.vatRate());
        p.setMinStock(in.minStock());
        p.setMaxStock(in.maxStock());
        p.setAccountingCode(in.accountingCode() == null || in.accountingCode().isBlank() ? null : in.accountingCode().trim());
        p.setActive(in.active());
        boolean tracked = in.tracked() == null || in.tracked();
        if (!tracked && p.getStockQty().signum() != 0) throw ApiException.rule("Stokta " + p.getStockQty().stripTrailingZeros().toPlainString() + " " + p.getUnit() + " var. Stok takibini kapatmadan önce sayımla sıfırlayın");
        p.setTracked(tracked);
        return dto(products.saveAndFlush(p));
    }
}
