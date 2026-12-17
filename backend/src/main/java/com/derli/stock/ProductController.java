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

    public record ProductInput(@NotBlank @Size(max = 60) String sku, @NotBlank @Size(max = 200) String name,
                               @NotNull Long typeId, @NotBlank @Size(max = 20) String unit,
                               @NotNull @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal salePrice,
                               @Min(0) @Max(100) int vatRate,
                               @PositiveOrZero @Digits(integer = 12, fraction = 3) BigDecimal minStock,
                               @NotNull @PositiveOrZero @Digits(integer = 12, fraction = 3) BigDecimal maxStock, boolean active) {}

    public record ProductDto(Long id, String sku, String name, Long typeId, String unit, BigDecimal salePrice,
                             int vatRate, BigDecimal stockQty, BigDecimal avgCost, BigDecimal minStock, BigDecimal maxStock,
                             boolean active, BigDecimal warnAt, boolean low) {
        static ProductDto of(Product p, BigDecimal defaultWarn) {
            BigDecimal warn = p.getMinStock() != null ? p.getMinStock() : defaultWarn;
            return new ProductDto(p.getId(), p.getSku(), p.getName(), p.getTypeId(), p.getUnit(), p.getSalePrice(),
                    p.getVatRate(), p.getStockQty(), p.getAvgCost(), p.getMinStock(), p.getMaxStock(), p.isActive(), warn,
                    warn.signum() > 0 && p.getStockQty().compareTo(warn) <= 0);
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
        return products.search(q.trim()).stream().map(p -> ProductDto.of(p, warn)).toList();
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

    @GetMapping("/{id}/moves")
    List<MoveDto> moves(@PathVariable Long id) {
        return moves.findTop100ByProductIdOrderByIdDesc(id).stream().map(m -> new MoveDto(m.getId(), m.getType(),
                m.getQty(), m.getUnitCost(), m.getBalanceAfter(), m.getReference(), m.getNote(), m.getCreatedAt(),
                m.getCreatedBy())).toList();
    }

    private ProductDto dto(Product p) {
        return ProductDto.of(p, settings.get().lowStockDefault());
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
        p.setActive(in.active());
        return dto(products.saveAndFlush(p));
    }
}
