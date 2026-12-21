package com.derli.device;

import com.derli.common.ApiException;
import com.derli.customer.Customer;
import com.derli.customer.CustomerRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/devices")
@RequiredArgsConstructor
@Transactional
public class DeviceController {
    private final DeviceRepository devices;
    private final CustomerRepository customers;
    private final MeterReadingRepository readings;
    private final MeterService meters;
    private final com.derli.stock.StockService stock;
    private final com.derli.settings.Modules modules;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    public record DeviceInput(@NotNull Long customerId, @NotBlank @Size(max = 80) String brand,
                              @NotBlank @Size(max = 120) String model, @NotBlank @Size(max = 80) String serialNo,
                              boolean color, @Size(max = 200) String location, LocalDate warrantyUntil,
                              @Min(1) @Max(60) Integer maintenanceMonths, LocalDate nextMaintenanceOn, boolean active, Long rentProductId,
                              @jakarta.validation.constraints.Pattern(regexp = "CUSTOMER|RENTED") String ownership,
                              Long siteId, @jakarta.validation.constraints.Pattern(regexp = "SOLD|OTHER") String origin, @Size(max = 120) String boughtFrom, Long saleId) {}

    public record DeviceDto(Long id, Long customerId, String customerTitle, String brand, String model, String serialNo,
                            boolean color, String location, LocalDate warrantyUntil, Integer maintenanceMonths,
                            LocalDate nextMaintenanceOn, boolean active, String ownership, Long productId,
                            Long siteId, String siteName, String origin, String boughtFrom, Long saleId, String saleNo) {
        static DeviceDto of(Device d, Map<Long, String> sites, Map<Long, String> sales) {
            return new DeviceDto(d.getId(), d.getCustomer().getId(), d.getCustomer().getTitle(), d.getBrand(),
                    d.getModel(), d.getSerialNo(), d.isColor(), d.getLocation(), d.getWarrantyUntil(),
                    d.getMaintenanceMonths(), d.getNextMaintenanceOn(), d.isActive(), d.getOwnership(), d.getProductId(),
                    d.getSiteId(), sites.get(d.getSiteId()), d.getOrigin(), d.getBoughtFrom(), d.getSaleId(), sales.get(d.getSaleId()));
        }
    }

    private DeviceDto dto(Device d) {
        return DeviceDto.of(d, names("select id, name from customer_site where id = :i", d.getSiteId()), names("select id, no from sale_order where id = :i", d.getSaleId()));
    }

    private Map<Long, String> names(String sql, Long id) {
        Map<Long, String> out = new HashMap<>();
        if (id != null || !sql.contains(":i")) (id == null ? jdbc.sql(sql) : jdbc.sql(sql).param("i", id)).query((rs, n) -> out.put(rs.getLong(1), rs.getString(2))).list();
        return out;
    }

    /** Başka yerden alınmış cihazlarda daha önce yazılan satıcı adları; formda öneri olarak çıkar. */
    @GetMapping("/bought-from")
    List<String> boughtFrom() {
        return jdbc.sql("select distinct bought_from from device where bought_from is not null order by 1").query(String.class).list();
    }

    public record ReadingInput(@NotNull LocalDate readOn, @PositiveOrZero long bw, @PositiveOrZero long color) {}
    public record ReadingDto(Long id, LocalDate readOn, long bw, long color, String createdBy) {
        static ReadingDto of(MeterReading r) {
            return new ReadingDto(r.getId(), r.getReadOn(), r.getBw(), r.getColor(), r.getCreatedBy());
        }
    }

    @GetMapping
    List<DeviceDto> list(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "0") long customerId) {
        Map<Long, String> sites = names("select id, name from customer_site", null), sales = names("select id, no from sale_order where id in (select sale_id from device where sale_id is not null)", null);
        List<Device> found = devices.search(q.trim(), customerId);
        // Cihazların müşterileri tek sorguda yüklenir; yoksa her 50 müşteri için ayrı sorgu gider (6.000 cihazda 60 sorgu)
        customers.findAllById(found.stream().map(d -> d.getCustomer().getId()).distinct().toList());
        return found.stream().map(d -> DeviceDto.of(d, sites, sales)).toList();
    }

    @GetMapping("/{id}")
    DeviceDto get(@PathVariable Long id) {
        return dto(find(id));
    }

    @PostMapping
    DeviceDto create(@Valid @RequestBody DeviceInput in) {
        Device d = new Device();
        if (in.rentProductId() != null) {
            // Stoktaki ürün kiraya verilir: satılabilir stoktan bir adet düşer, mülkiyet bizde kalır
            if (!modules.has(com.derli.settings.Modules.STOK)) throw ApiException.rule("Stoktan kiraya vermek için Stok uygulaması açık olmalı");
            d.setRentCost(stock.issue(in.rentProductId(), java.math.BigDecimal.ONE, com.derli.stock.StockMove.Type.RENTAL, "Kiraya verildi: " + in.serialNo().trim().toUpperCase(Locale.ROOT)));
            d.setProductId(in.rentProductId());
            d.setOwnership("RENTED");
        }
        return save(d, in);
    }

    /** Kiradaki cihaz geri döndü: stoğa çıktığı maliyetle girer, cihaz kartı pasife alınır (geçmişi durur). */
    @PostMapping("/{id}/return-rental")
    DeviceDto returnRental(@PathVariable Long id) {
        Device d = find(id);
        if (!"RENTED".equals(d.getOwnership())) throw ApiException.rule("Bu cihaz kirada değil");
        stock.giveBack(d.getProductId(), java.math.BigDecimal.ONE, d.getRentCost(), "Kiradan döndü: " + d.getSerialNo());
        d.setOwnership("RETURNED");
        d.setActive(false);
        return dto(d);
    }

    @PutMapping("/{id}")
    DeviceDto update(@PathVariable Long id, @Valid @RequestBody DeviceInput in) {
        return save(find(id), in);
    }

    @GetMapping("/{id}/readings")
    List<ReadingDto> readings(@PathVariable Long id) {
        return readings.findTop50ByDeviceIdOrderByIdDesc(id).stream().map(ReadingDto::of).toList();
    }

    @PostMapping("/{id}/readings")
    ReadingDto addReading(@PathVariable Long id, @Valid @RequestBody ReadingInput in) {
        return ReadingDto.of(meters.add(find(id), in.readOn(), in.bw(), in.color()));
    }

    private Device find(Long id) {
        return devices.findById(id).orElseThrow(() -> ApiException.notFound("Cihaz"));
    }

    private DeviceDto save(Device d, DeviceInput in) {
        Customer c = customers.findById(in.customerId()).orElseThrow(() -> ApiException.notFound("Müşteri"));
        d.setCustomer(c);
        d.setBrand(in.brand().trim());
        d.setModel(in.model().trim());
        d.setSerialNo(in.serialNo().trim().toUpperCase(Locale.ROOT));
        d.setColor(in.color());
        d.setLocation(in.location());
        d.setWarrantyUntil(in.warrantyUntil());
        d.setMaintenanceMonths(in.maintenanceMonths());
        d.setNextMaintenanceOn(in.maintenanceMonths() == null ? null : in.nextMaintenanceOn() != null
                ? in.nextMaintenanceOn() : LocalDate.now().plusMonths(in.maintenanceMonths()));
        d.setActive(in.active());
        // Stoktan çıkmamış cihazın kimin olduğu elle işaretlenebilir (program kurulmadan önce kiraya verilmiş cihazlar için)
        if (in.ownership() != null && d.getProductId() == null) d.setOwnership(in.ownership());
        if (in.siteId() != null && jdbc.sql("select count(*) from customer_site where id = :s and customer_id = :c").param("s", in.siteId()).param("c", c.getId()).query(Long.class).single() == 0)
            throw ApiException.rule("Seçilen şube bu müşteriye ait değil");
        d.setSiteId(in.siteId());
        // Nereden alındığı yalnızca müşterinin kendi cihazında anlamlıdır; kiralık cihaz bizimdir
        boolean own = "CUSTOMER".equals(d.getOwnership());
        d.setOrigin(own ? in.origin() : null);
        d.setBoughtFrom(own && "OTHER".equals(in.origin()) && in.boughtFrom() != null && !in.boughtFrom().isBlank() ? in.boughtFrom().trim() : null);
        if (own && "SOLD".equals(in.origin()) && in.saleId() != null) {
            if (jdbc.sql("select count(*) from sale_order where id = :s and customer_id = :c").param("s", in.saleId()).param("c", c.getId()).query(Long.class).single() == 0)
                throw ApiException.rule("Seçilen satış bu müşteriye ait değil");
            d.setSaleId(in.saleId());
        } else d.setSaleId(null);
        return dto(devices.saveAndFlush(d));
    }
}
