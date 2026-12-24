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
    private final com.derli.security.Access access;
    private final com.derli.settings.SettingsController settings;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    public record OpenInput(@NotNull Long customerId, Long deviceId, @NotNull Long typeId,
                            @NotNull Ticket.Priority priority, @NotBlank @Size(max = 2000) String complaint, Long technicianId,
                            @Valid TicketService.Workshop workshop, Long withTicketId) {}
    public record CustodyInput(@NotNull Ticket.Custody to, @Size(max = 120) String note) {}
    public record QuoteInput(@NotNull Ticket.Quote status, @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal amount, @Size(max = 1000) String note) {}
    /** Fişte görünen firma bilgisi; ayarların geri kalanı teknisyene gitmez. */
    public record Company(String name, String phone, String address, String terms) {}
    public record AssignInput(Long technicianId) {}
    public record StatusInput(@NotNull Ticket.Status status, @Size(max = 2000) String resolution) {}
    public record BillingInput(boolean laborCovered, boolean partsCovered,
                               @NotNull @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal laborRate,
                               @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal laborFee) {}
    public record PartInput(@NotNull Long productId, @NotNull @Positive @Digits(integer = 12, fraction = 3) BigDecimal qty,
                            @PositiveOrZero @Digits(integer = 13, fraction = 2) BigDecimal unitPrice) {}
    public record WorkInput(@NotNull LocalDate date, @Min(1) @Max(1440) int minutes, @Size(max = 500) String note) {}
    public record MeterInput(@PositiveOrZero long bw, @PositiveOrZero long color) {}
    public record Billed(Long invoiceId) {}

    public record TicketRow(Long id, String no, Long customerId, String customerTitle, Long deviceId, String deviceLabel,
                            Ticket.Type type, Long typeId, Ticket.Priority priority, Ticket.Status status, String complaint,
                            Long technicianId, String technicianName, Ticket.Coverage coverage, Instant openedAt,
                            Instant completedAt, boolean invoiced, boolean toInvoice, Ticket.Place place, Ticket.Custody custody,
                            String itemName, LocalDate promisedOn, Instant receivedAt, Ticket.Quote quoteStatus, String shelf, Long branchId, Long stageId, Long faultGroupId, Long stateId, BigDecimal laborFee, boolean closedUnbilled) {
        static TicketRow of(Ticket t) {
            return of(t, false);
        }

        static TicketRow of(Ticket t, boolean toInvoice) {
            Device d = t.getDevice();
            AppUser u = t.getTechnician();
            return new TicketRow(t.getId(), t.getNo(), t.getCustomer().getId(), t.getCustomer().getTitle(),
                    d == null ? null : d.getId(), d == null ? null : d.label(), t.getType(), t.getTypeId(), t.getPriority(), t.getStatus(),
                    t.getComplaint(), u == null ? null : u.getId(), u == null ? null : u.getFullName(), t.getCoverage(),
                    t.getOpenedAt(), t.getCompletedAt(), t.getInvoice() != null, toInvoice,
                    t.getPlace(), t.getCustody(), t.getItemName(), t.getPromisedOn(), t.getReceivedAt(), t.getQuoteStatus(), t.getShelf(), t.getBranchId(), t.getStageId(), t.getFaultGroupId(), t.getStateId(), t.getLaborFee(), t.isClosedUnbilled());
        }
    }
    public record PartDto(Long id, String name, BigDecimal qty, String unit, BigDecimal unitPrice, BigDecimal net) {}
    public record WorkDto(Long id, Long userId, String userName, LocalDate date, int minutes, String note) {}
    public record EventDto(Instant at, String by, String message) {}
    public record TicketDetail(TicketRow ticket, String customerPhone, String customerAddress, String deviceLocation,
                               boolean deviceColor, String resolution, boolean laborCovered, boolean partsCovered,
                               BigDecimal laborRate, Long invoiceId, List<PartDto> parts, List<WorkDto> work,
                               List<EventDto> events, int totalMinutes, BigDecimal billableNet, String accessories, String conditionNote,
                               Instant deliveredAt, String deliveredTo, String loaner, boolean loanerReturned, BigDecimal quoteAmount, String quoteNote, Company company,
                               BigDecimal unbilledAmount, String siteName) {}

    @GetMapping
    List<TicketRow> list(@RequestParam(defaultValue = "0") long customerId, @RequestParam(defaultValue = "0") long deviceId) {
        AppUser me = currentUser.get();
        long technicianId = !access.has("servis.hepsi") ? me.getId() : 0;
        Set<Long> toInvoice = technicianId == 0 ? tickets.idsToInvoice() : Set.of();
        return tickets.list(customerId, deviceId, technicianId).stream().filter(t -> com.derli.common.BranchScope.sees(t.getBranchId()))
                .map(t -> TicketRow.of(t, toInvoice.contains(t.getId()))).toList();
    }

    @GetMapping("/{id}")
    TicketDetail get(@PathVariable Long id) {
        Ticket t = service.find(id);
        List<TicketPart> ps = parts.findByTicketIdOrderById(id);
        List<WorkLog> ws = logs.findByTicketIdOrderById(id);
        BigDecimal billable = service.billable(t);
        Device d = t.getDevice();
        var s = settings.get();
        // Kayıt müşterinin bir şubesine aitse teknisyen o şubenin adresine gider
        record SiteRow(String name, String address) {}
        SiteRow site = t.getSiteId() == null ? null : jdbc.sql("select name, concat_ws(', ', address, district, city) as address from customer_site where id = :i").param("i", t.getSiteId()).query(SiteRow.class).optional().orElse(null);
        return new TicketDetail(TicketRow.of(t), t.getCustomer().getPhone(), site != null && !site.address().isBlank() ? site.address() : t.getCustomer().getAddress(),
                d == null ? null : d.getLocation(), d != null && d.isColor(), t.getResolution(), t.isLaborCovered(),
                t.isPartsCovered(), t.getLaborRate(), t.getInvoice() == null ? null : t.getInvoice().getId(),
                ps.stream().map(p -> new PartDto(p.getId(), p.getProduct().getName(), p.getQty(), p.getProduct().getUnit(),
                        p.getUnitPrice(), InvoiceTotals.lineNet(p.getQty(), p.getUnitPrice()))).toList(),
                ws.stream().map(w -> new WorkDto(w.getId(), w.getUser().getId(), w.getUser().getFullName(), w.getWorkDate(),
                        w.getMinutes(), w.getNote())).toList(),
                events.findByTicketIdOrderByIdDesc(id).stream()
                        .map(e -> new EventDto(e.getAt(), e.getByUser(), e.getMessage())).toList(),
                ws.stream().mapToInt(WorkLog::getMinutes).sum(), billable, t.getAccessories(), t.getConditionNote(), t.getDeliveredAt(),
                t.getDeliveredTo(), t.getLoaner(), t.isLoanerReturned(), t.getQuoteAmount(), t.getQuoteNote(), new Company(s.companyName(), s.phone(),
                java.util.stream.Stream.of(s.address(), s.district(), s.city()).filter(x -> !x.isBlank()).collect(java.util.stream.Collectors.joining(", ")), s.workshopTerms()),
                t.getUnbilledAmount(), site == null ? null : site.name());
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
        Ticket t = service.open(c, d, in.typeId(), in.priority(), in.complaint(), in.technicianId(), in.workshop());
        if (in.withTicketId() != null) service.joinVisit(t, in.withTicketId());
        return TicketRow.of(t);
    }

    @GetMapping("/{id}/meter")
    TicketService.Meter meter(@PathVariable Long id) {
        return service.lastMeter(id);
    }

    /** Aynı ziyarette bakılan diğer cihazların kayıtları. */
    @GetMapping("/{id}/siblings")
    List<TicketRow> siblings(@PathVariable Long id) {
        return service.siblings(id).stream().map(TicketRow::of).toList();
    }

    @PutMapping("/{id}/workshop")
    void workshop(@PathVariable Long id, @Valid @RequestBody TicketService.Workshop in) {
        service.workshop(id, in);
    }

    @PostMapping("/{id}/custody")
    void custody(@PathVariable Long id, @Valid @RequestBody CustodyInput in) {
        service.custody(id, in.to(), in.note());
    }

    @PutMapping("/{id}/quote")
    void quote(@PathVariable Long id, @Valid @RequestBody QuoteInput in) {
        service.quote(id, in.status(), in.amount(), in.note());
    }

    @PutMapping("/{id}/technician")
    void assign(@PathVariable Long id, @RequestBody AssignInput in) {
        service.assign(id, in.technicianId());
    }

    public record FaultInput(Long groupId) {}

    @PutMapping("/{id}/fault")
    void fault(@PathVariable Long id, @RequestBody FaultInput in) {
        service.setFaultGroup(id, in.groupId());
    }

    public record StageInput(Long stageId) {}

    /** Atölye aşaması; kaydı görebilen herkes (teknisyen kendi işinde) değiştirebilir. */
    @PutMapping("/{id}/stage")
    void stage(@PathVariable Long id, @RequestBody StageInput in) {
        service.setStage(id, in.stageId());
    }

    @PutMapping("/{id}/status")
    void status(@PathVariable Long id, @Valid @RequestBody StatusInput in) {
        service.move(id, in.status(), in.resolution());
    }

    public record StateInput(@jakarta.validation.constraints.NotNull Long stateId, String resolution) {}

    /** Firmanın tanımladığı duruma geçiş. */
    @PutMapping("/{id}/state")
    void state(@PathVariable Long id, @Valid @RequestBody StateInput in) {
        service.moveTo(id, in.stateId(), in.resolution());
    }

    @PutMapping("/{id}/billing")
    void billing(@PathVariable Long id, @Valid @RequestBody BillingInput in) {
        service.setBilling(id, in.laborCovered(), in.partsCovered(), in.laborRate(), in.laborFee());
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

    /** Aynı ziyaretteki tamamlanmış kayıtları tek faturada toplar. */
    @PostMapping("/{id}/invoice-visit")
    Billed invoiceVisit(@PathVariable Long id) {
        return new Billed(service.invoiceVisit(id).getId());
    }

    @PostMapping("/{id}/invoice")
    Billed invoice(@PathVariable Long id) {
        return new Billed(service.invoice(id).getId());
    }

    /** Fatura kesilmeyecek: KDV'siz tutar müşteriye borç yazılır. */
    @PostMapping("/{id}/close-unbilled")
    void closeUnbilled(@PathVariable Long id) {
        service.closeUnbilled(id);
    }

    @PostMapping("/{id}/reopen-billing")
    void reopenBilling(@PathVariable Long id) {
        service.reopenBilling(id);
    }
}
