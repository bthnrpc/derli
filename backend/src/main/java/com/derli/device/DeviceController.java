package com.derli.device;

import com.derli.common.ApiException;
import com.derli.customer.Customer;
import com.derli.customer.CustomerRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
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

    public record DeviceInput(@NotNull Long customerId, @NotBlank @Size(max = 80) String brand,
                              @NotBlank @Size(max = 120) String model, @NotBlank @Size(max = 80) String serialNo,
                              boolean color, @Size(max = 200) String location, LocalDate warrantyUntil,
                              @Min(1) @Max(60) Integer maintenanceMonths, LocalDate nextMaintenanceOn, boolean active) {}

    public record DeviceDto(Long id, Long customerId, String customerTitle, String brand, String model, String serialNo,
                            boolean color, String location, LocalDate warrantyUntil, Integer maintenanceMonths,
                            LocalDate nextMaintenanceOn, boolean active) {
        static DeviceDto of(Device d) {
            return new DeviceDto(d.getId(), d.getCustomer().getId(), d.getCustomer().getTitle(), d.getBrand(),
                    d.getModel(), d.getSerialNo(), d.isColor(), d.getLocation(), d.getWarrantyUntil(),
                    d.getMaintenanceMonths(), d.getNextMaintenanceOn(), d.isActive());
        }
    }

    public record ReadingInput(@NotNull LocalDate readOn, @PositiveOrZero long bw, @PositiveOrZero long color) {}
    public record ReadingDto(Long id, LocalDate readOn, long bw, long color, String createdBy) {
        static ReadingDto of(MeterReading r) {
            return new ReadingDto(r.getId(), r.getReadOn(), r.getBw(), r.getColor(), r.getCreatedBy());
        }
    }

    @GetMapping
    List<DeviceDto> list(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "0") long customerId) {
        return devices.search(q.trim(), customerId).stream().map(DeviceDto::of).toList();
    }

    @GetMapping("/{id}")
    DeviceDto get(@PathVariable Long id) {
        return DeviceDto.of(find(id));
    }

    @PostMapping
    DeviceDto create(@Valid @RequestBody DeviceInput in) {
        return save(new Device(), in);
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
        return DeviceDto.of(devices.saveAndFlush(d));
    }
}
