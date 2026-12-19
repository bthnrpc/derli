package com.derli.contract;

import com.derli.common.ApiException;
import com.derli.device.Device;
import com.derli.device.DeviceRepository;
import com.derli.device.MeterService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.BinaryOperator;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/contracts")
@RequiredArgsConstructor
@Transactional
public class ContractController {
    private final ContractRepository contracts;
    private final ContractPeriodRepository periods;
    private final ContractService service;
    private final DeviceRepository devices;
    private final MeterService meters;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    public record ContractInput(@NotNull Long deviceId, @NotNull LocalDate startOn, @NotNull LocalDate endOn,
                                @NotNull @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal monthlyFee,
                                @PositiveOrZero long includedBw, @PositiveOrZero long includedColor,
                                @NotNull @PositiveOrZero @Digits(integer = 11, fraction = 4) BigDecimal bwPrice,
                                @NotNull @PositiveOrZero @Digits(integer = 11, fraction = 4) BigDecimal colorPrice,
                                @Min(0) @Max(100) int vatRate, @PositiveOrZero long startBw, @PositiveOrZero long startColor,
                                boolean coversLabor, boolean coversParts, Long typeId) {}

    public record ContractDto(Long id, Long deviceId, String deviceLabel, Long customerId, String customerTitle,
                              LocalDate startOn, LocalDate endOn, BigDecimal monthlyFee, long includedBw, long includedColor,
                              BigDecimal bwPrice, BigDecimal colorPrice, int vatRate, boolean coversLabor,
                              boolean coversParts, boolean active, String lastPeriod, Long typeId) {
        static ContractDto of(Contract c, String lastPeriod) {
            Device d = c.getDevice();
            return new ContractDto(c.getId(), d.getId(), d.label(), d.getCustomer().getId(), d.getCustomer().getTitle(),
                    c.getStartOn(), c.getEndOn(), c.getMonthlyFee(), c.getIncludedBw(), c.getIncludedColor(), c.getBwPrice(),
                    c.getColorPrice(), c.getVatRate(), c.isCoversLabor(), c.isCoversParts(), c.isActive(), lastPeriod, c.getTypeId());
        }
    }
    public record Billed(Long invoiceId) {}

    @GetMapping
    List<ContractDto> list(@RequestParam(defaultValue = "0") long customerId) {
        Map<Long, String> last = periods.findByCancelledFalse().stream().collect(Collectors.toMap(
                p -> p.getContract().getId(), ContractPeriod::getPeriod, BinaryOperator.maxBy(Comparator.naturalOrder())));
        return contracts.list(customerId).stream().map(c -> ContractDto.of(c, last.get(c.getId()))).toList();
    }

    @PostMapping
    ContractDto create(@Valid @RequestBody ContractInput in) {
        if (in.endOn().isBefore(in.startOn())) throw ApiException.rule("Bitiş tarihi başlangıçtan önce olamaz");
        if (in.monthlyFee().signum() == 0 && in.bwPrice().signum() == 0 && in.colorPrice().signum() == 0)
            throw ApiException.rule("Aylık ücret veya kopya fiyatlarından en az biri girilmeli");
        Device d = devices.findById(in.deviceId()).orElseThrow(() -> ApiException.notFound("Cihaz"));
        // Başlangıç sayacı bir okuma olarak da kaydedilir; son okumadan küçükse burada reddedilir
        meters.add(d, LocalDate.now(), in.startBw(), in.startColor());
        Contract c = new Contract();
        c.setDevice(d);
        c.setStartOn(in.startOn());
        c.setEndOn(in.endOn());
        c.setMonthlyFee(in.monthlyFee());
        c.setIncludedBw(in.includedBw());
        c.setIncludedColor(in.includedColor());
        c.setBwPrice(in.bwPrice());
        c.setColorPrice(in.colorPrice());
        c.setVatRate(in.vatRate());
        c.setStartBw(in.startBw());
        c.setStartColor(in.startColor());
        c.setCoversLabor(in.coversLabor());
        c.setCoversParts(in.coversParts());
        if (in.typeId() != null && jdbc.sql("select count(*) from definition where id = :i and kind = 'CONTRACT_TYPE'").param("i", in.typeId()).query(Long.class).single() == 0) throw ApiException.notFound("Sözleşme türü");
        c.setTypeId(in.typeId());
        return ContractDto.of(contracts.saveAndFlush(c), null);
    }

    @PostMapping("/{id}/deactivate")
    void deactivate(@PathVariable Long id) {
        service.find(id).setActive(false);
    }

    @GetMapping("/{id}/preview")
    ContractService.Preview preview(@PathVariable Long id) {
        return service.preview(id);
    }

    @PostMapping("/{id}/bill")
    Billed bill(@PathVariable Long id) {
        return new Billed(service.bill(id).getId());
    }
}
