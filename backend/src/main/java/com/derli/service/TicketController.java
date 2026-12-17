package com.derli.service;

import com.derli.billing.InvoiceTotals;
import com.derli.common.ApiException;
import com.derli.customer.Customer;
import com.derli.customer.CustomerRepository;
import com.derli.device.Device;
import com.derli.device.DeviceRepository;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/tickets")
@RequiredArgsConstructor
@Transactional
public class TicketController {
    private final TicketService service;
    private final TicketRepository tickets;
    private final TicketPartRepository parts;
    private final WorkLogRepository logs;
    private final TicketEventRepository events;
    private final CustomerRepository customers;
    private final DeviceRepository devices;
    private final CurrentUser currentUser;

    public record OpenInput(@NotNull Long customerId, Long deviceId, @NotNull Long typeId,
                            @NotNull Ticket.Priority priority, @NotBlank @Size(max = 2000) String complaint, Long technicianId) {}
    public record AssignInput(Long technicianId) {}
    public record StatusInput(@NotNull Ticket.Status status, @Size(max = 2000) String resolution) {}
    public record BillingInput(boolean laborCovered, boolean partsCovered,
                               @NotNull @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal laborRate) {}
    public record PartInput(@NotNull Long productId, @NotNull @Positive @Digits(integer = 12, fraction = 3) BigDecimal qty,
                            @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal unitPrice) {}
    public record WorkInput(@NotNull LocalDate date, @Min(1) @Max(1440) int minutes, @Size(max = 500) String note) {}
    public record MeterInput(@PositiveOrZero long bw, @PositiveOrZero long color) {}
    public record Billed(Long invoiceId) {}

    public record TicketRow(Long id, String no, Long customerId, String customerTitle, Long deviceId, String deviceLabel,
                            Ticket.Type type, Long typeId, Ticket.Priority priority, Ticket.Status status, String complaint,
                            Long technicianId, String technicianName, Ticket.Coverage coverage, Instant openedAt,
                            Instant completedAt, boolean invoiced, boolean toInvoice) {
        static TicketRow of(Ticket t) {
            return of(t, false);
        }

        static TicketRow of(Ticket t, boolean toInvoice) {
            Device d = t.getDevice();
            AppUser u = t.getTechnician();
            return new TicketRow(t.getId(), t.getNo(), t.getCustomer().getId(), t.getCustomer().getTitle(),
                    d == null ? null : d.getId(), d == null ? null : d.label(), t.getType(), t.getTypeId(), t.getPriority(), t.getStatus(),
                    t.getComplaint(), u == null ? null : u.getId(), u == null ? null : u.getFullName(), t.getCoverage(),
                    t.getOpenedAt(), t.getCompletedAt(), t.getInvoice() != null, toInvoice);
        }
    }
    public record PartDto(Long id, String name, BigDecimal qty, String unit, BigDecimal unitPrice, BigDecimal net) {}
    public record WorkDto(Long id, Long userId, String userName, LocalDate date, int minutes, String note) {}
    public record EventDto(Instant at, String by, String message) {}
    public record TicketDetail(TicketRow ticket, String customerPhone, String customerAddress, String deviceLocation,
                               boolean deviceColor, String resolution, boolean laborCovered, boolean partsCovered,
                               BigDecimal laborRate, Long invoiceId, List<PartDto> parts, List<WorkDto> work,
                               List<EventDto> events, int totalMinutes, BigDecimal billableNet) {}

    @GetMapping
    List<TicketRow> list(@RequestParam(defaultValue = "0") long customerId, @RequestParam(defaultValue = "0") long deviceId) {
        AppUser me = currentUser.get();
        long technicianId = me.getRole() == AppUser.Role.TECHNICIAN ? me.getId() : 0;
        Set<Long> toInvoice = technicianId == 0 ? tickets.idsToInvoice() : Set.of();
        return tickets.list(customerId, deviceId, technicianId).stream()
                .map(t -> TicketRow.of(t, toInvoice.contains(t.getId()))).toList();
    }

    @GetMapping("/{id}")
    TicketDetail get(@PathVariable Long id) {
        Ticket t = service.find(id);
        List<TicketPart> ps = parts.findByTicketIdOrderById(id);
        List<WorkLog> ws = logs.findByTicketIdOrderById(id);
        BigDecimal billable = BigDecimal.ZERO;
        if (!t.isLaborCovered()) billable = billable.add(InvoiceTotals.lineNet(TicketService.hours(ws), t.getLaborRate()));
        if (!t.isPartsCovered())
            for (TicketPart p : ps) billable = billable.add(InvoiceTotals.lineNet(p.getQty(), p.getUnitPrice()));
        Device d = t.getDevice();
        return new TicketDetail(TicketRow.of(t), t.getCustomer().getPhone(), t.getCustomer().getAddress(),
                d == null ? null : d.getLocation(), d != null && d.isColor(), t.getResolution(), t.isLaborCovered(),
                t.isPartsCovered(), t.getLaborRate(), t.getInvoice() == null ? null : t.getInvoice().getId(),
                ps.stream().map(p -> new PartDto(p.getId(), p.getProduct().getName(), p.getQty(), p.getProduct().getUnit(),
                        p.getUnitPrice(), InvoiceTotals.lineNet(p.getQty(), p.getUnitPrice()))).toList(),
                ws.stream().map(w -> new WorkDto(w.getId(), w.getUser().getId(), w.getUser().getFullName(), w.getWorkDate(),
                        w.getMinutes(), w.getNote())).toList(),
                events.findByTicketIdOrderByIdDesc(id).stream()
                        .map(e -> new EventDto(e.getAt(), e.getByUser(), e.getMessage())).toList(),
                ws.stream().mapToInt(WorkLog::getMinutes).sum(), billable);
    }

    @GetMapping("/device-stats/{deviceId}")
    FailureStats deviceStats(@PathVariable Long deviceId) {
        return service.deviceStats(deviceId);
    }

    @PostMapping
    TicketRow open(@Valid @RequestBody OpenInput in) {
        Customer c = customers.findById(in.customerId()).orElseThrow(() -> ApiException.notFound("Müşteri"));
        Device d = in.deviceId() == null ? null
                : devices.findById(in.deviceId()).orElseThrow(() -> ApiException.notFound("Cihaz"));
        return TicketRow.of(service.open(c, d, in.typeId(), in.priority(), in.complaint(), in.technicianId()));
    }

    @PutMapping("/{id}/technician")
    void assign(@PathVariable Long id, @RequestBody AssignInput in) {
        service.assign(id, in.technicianId());
    }

    @PutMapping("/{id}/status")
    void status(@PathVariable Long id, @Valid @RequestBody StatusInput in) {
        service.move(id, in.status(), in.resolution());
    }

    @PutMapping("/{id}/billing")
    void billing(@PathVariable Long id, @Valid @RequestBody BillingInput in) {
        service.setBilling(id, in.laborCovered(), in.partsCovered(), in.laborRate());
    }

    @PostMapping("/{id}/parts")
    void addPart(@PathVariable Long id, @Valid @RequestBody PartInput in) {
        service.addPart(id, in.productId(), in.qty(), in.unitPrice());
    }

    @DeleteMapping("/{id}/parts/{partId}")
    void removePart(@PathVariable Long id, @PathVariable Long partId) {
        service.removePart(id, partId);
    }

    @PostMapping("/{id}/work")
    void addWork(@PathVariable Long id, @Valid @RequestBody WorkInput in) {
        service.addWork(id, in.date(), in.minutes(), in.note());
    }

    @DeleteMapping("/{id}/work/{workId}")
    void removeWork(@PathVariable Long id, @PathVariable Long workId) {
        service.removeWork(id, workId);
    }

    @PostMapping("/{id}/meter")
    void meter(@PathVariable Long id, @Valid @RequestBody MeterInput in) {
        service.addMeter(id, in.bw(), in.color());
    }

    @PostMapping("/{id}/invoice")
    Billed invoice(@PathVariable Long id) {
        return new Billed(service.invoice(id).getId());
    }
}
