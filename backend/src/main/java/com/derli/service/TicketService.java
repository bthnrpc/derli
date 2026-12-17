package com.derli.service;

import com.derli.billing.Invoice;
import com.derli.billing.InvoiceCancelled;
import com.derli.billing.InvoiceService;
import com.derli.common.ApiException;
import com.derli.common.DocumentNumbers;
import com.derli.contract.ContractRepository;
import com.derli.customer.Customer;
import com.derli.device.Device;
import com.derli.device.MeterService;
import com.derli.security.AppUser;
import com.derli.security.AppUserRepository;
import com.derli.security.CurrentUser;
import com.derli.settings.Definitions;
import com.derli.settings.Modules;
import com.derli.settings.SettingsController;
import com.derli.stock.Product;
import com.derli.stock.ProductRepository;
import com.derli.stock.StockMove;
import com.derli.stock.StockService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Servis kaydının tüm iş kuralları. Teknisyen yalnızca kendi ve atanmamış kayıtlara erişir. */
@Service
@Transactional
@RequiredArgsConstructor
public class TicketService {
    private final TicketRepository tickets;
    private final TicketPartRepository parts;
    private final WorkLogRepository logs;
    private final TicketEventRepository events;
    private final ContractRepository contracts;
    private final ProductRepository products;
    private final AppUserRepository users;
    private final StockService stock;
    private final InvoiceService invoices;
    private final MeterService meters;
    private final DocumentNumbers numbers;
    private final CurrentUser currentUser;
    private final SettingsController settings;
    private final Definitions definitions;
    private final Modules modules;

    @Transactional(readOnly = true)
    public Ticket find(Long id) {
        Ticket t = tickets.findById(id).orElseThrow(() -> ApiException.notFound("Servis kaydı"));
        AppUser me = currentUser.get();
        if (me.getRole() == AppUser.Role.TECHNICIAN && t.getTechnician() != null
                && !t.getTechnician().getId().equals(me.getId())) throw ApiException.forbidden();
        return t;
    }

    public Ticket open(Customer customer, Device device, Long typeId, Ticket.Priority priority, String complaint,
                       Long technicianId) {
        if (device != null && !device.getCustomer().getId().equals(customer.getId()))
            throw ApiException.rule("Seçilen cihaz bu müşteriye ait değil");
        Ticket t = new Ticket();
        t.setNo(numbers.next("SRV"));
        t.setCustomer(customer);
        t.setDevice(device);
        Definitions.Definition type = definitions.require(Definitions.Kind.TICKET_TYPE, typeId, "Servis türü");
        t.setTypeId(typeId);
        t.setType(Ticket.Type.valueOf(type.behavior()));
        t.setPriority(priority);
        t.setComplaint(complaint.trim());
        t.setLaborRate(settings.get().hourlyRate());
        detectCoverage(t);
        tickets.saveAndFlush(t);
        log(t, "Kayıt açıldı");
        if (technicianId != null) assign(t.getId(), technicianId);
        return t;
    }

    /** Önce garanti, sonra sözleşme. Garanti ikisini de, sözleşme işaretlendiği kadarını kapsar. */
    private void detectCoverage(Ticket t) {
        Device d = t.getDevice();
        if (d == null) return;
        LocalDate today = LocalDate.now();
        if (d.getWarrantyUntil() != null && !d.getWarrantyUntil().isBefore(today)) {
            t.setCoverage(Ticket.Coverage.WARRANTY);
            t.setLaborCovered(true);
            t.setPartsCovered(true);
            return;
        }
        contracts.findCovering(d.getId(), today).ifPresent(c -> {
            t.setCoverage(Ticket.Coverage.CONTRACT);
            t.setLaborCovered(c.isCoversLabor());
            t.setPartsCovered(c.isCoversParts());
        });
    }

    public Ticket assign(Long id, Long technicianId) {
        Ticket t = editable(id);
        AppUser me = currentUser.get();
        if (me.getRole() == AppUser.Role.TECHNICIAN && !Objects.equals(me.getId(), technicianId))
            throw ApiException.rule("Teknisyen kaydı yalnızca kendi üstüne alabilir");
        AppUser tech = technicianId == null ? null : users.findById(technicianId).filter(AppUser::isActive)
                .orElseThrow(() -> ApiException.notFound("Teknisyen"));
        t.setTechnician(tech);
        log(t, tech == null ? "Atama kaldırıldı" : "Atandı: " + tech.getFullName());
        return t;
    }

    public Ticket setBilling(Long id, boolean laborCovered, boolean partsCovered, BigDecimal laborRate) {
        requireOffice();
        Ticket t = find(id);
        if (t.getInvoice() != null) throw ApiException.rule("Faturalanmış kayıt değiştirilemez");
        t.setLaborCovered(laborCovered);
        t.setPartsCovered(partsCovered);
        t.setLaborRate(laborRate);
        log(t, "Ücretlendirme güncellendi");
        return t;
    }

    public Ticket move(Long id, Ticket.Status next, String resolution) {
        Ticket t = find(id);
        if (!t.getStatus().canMoveTo(next)) throw ApiException.rule("Bu durum değişikliği yapılamaz");
        if (t.getInvoice() != null) throw ApiException.rule("Faturalanmış kayıt yeniden açılamaz, önce faturayı iptal edin");
        if (next == Ticket.Status.CANCELLED && parts.existsByTicketId(id))
            throw ApiException.rule("İptal etmeden önce kullanılan parçaları çıkarın");
        if (next == Ticket.Status.COMPLETED) {
            if (resolution == null || resolution.isBlank()) throw ApiException.rule("Yapılan işlemi yazmadan kayıt kapatılamaz");
            if (t.getTechnician() == null) throw ApiException.rule("Kapatmadan önce teknisyen atanmalı");
            t.setResolution(resolution.trim());
            if (t.getType() == Ticket.Type.MAINTENANCE && t.getDevice() != null) t.getDevice().maintenanceDone(LocalDate.now());
        }
        t.setCompletedAt(next == Ticket.Status.COMPLETED ? Instant.now() : null);
        t.setStatus(next);
        log(t, switch (next) {
            case IN_PROGRESS -> "İşleme alındı";
            case WAITING_PART -> "Parça bekleniyor";
            case COMPLETED -> "Tamamlandı";
            case CANCELLED -> "İptal edildi";
            case OPEN -> "Açıldı";
        });
        return t;
    }

    /** Parça anında stoktan düşer. unitPrice boşsa ürünün satış fiyatı kullanılır. */
    public void addPart(Long id, Long productId, BigDecimal qty, BigDecimal unitPrice) {
        requireModule(Modules.STOK);
        Ticket t = editable(id);
        if (unitPrice != null) requireOffice();
        Product p = products.findById(productId).orElseThrow(() -> ApiException.notFound("Ürün"));
        TicketPart part = new TicketPart();
        part.setTicket(t);
        part.setProduct(p);
        part.setQty(qty);
        part.setUnitPrice(unitPrice != null ? unitPrice : p.getSalePrice());
        part.setUnitCost(stock.issue(productId, qty, StockMove.Type.SERVICE, t.getNo()));
        parts.save(part);
        log(t, "Parça eklendi: %s x %s".formatted(qty.stripTrailingZeros().toPlainString(), p.getName()));
    }

    public void removePart(Long id, Long partId) {
        Ticket t = editable(id);
        TicketPart part = parts.findById(partId).filter(x -> x.getTicket().getId().equals(id))
                .orElseThrow(() -> ApiException.notFound("Parça"));
        stock.giveBack(part.getProduct().getId(), part.getQty(), part.getUnitCost(), t.getNo());
        log(t, "Parça çıkarıldı: " + part.getProduct().getName());
        parts.delete(part);
    }

    public void addWork(Long id, LocalDate date, int minutes, String note) {
        Ticket t = editable(id);
        if (date.isAfter(LocalDate.now())) throw ApiException.rule("İleri tarihli çalışma girilemez");
        WorkLog w = new WorkLog();
        w.setTicket(t);
        w.setUser(currentUser.get());
        w.setWorkDate(date);
        w.setMinutes(minutes);
        w.setNote(note);
        logs.save(w);
        log(t, "Çalışma eklendi: %d dk".formatted(minutes));
    }

    public void removeWork(Long id, Long workId) {
        Ticket t = editable(id);
        WorkLog w = logs.findById(workId).filter(x -> x.getTicket() != null && x.getTicket().getId().equals(id))
                .orElseThrow(() -> ApiException.notFound("Çalışma kaydı"));
        AppUser me = currentUser.get();
        if (me.getRole() == AppUser.Role.TECHNICIAN && !w.getUser().getId().equals(me.getId())) throw ApiException.forbidden();
        log(t, "Çalışma silindi: %d dk".formatted(w.getMinutes()));
        logs.delete(w);
    }

    public void addMeter(Long id, long bw, long color) {
        Ticket t = editable(id);
        if (t.getDevice() == null) throw ApiException.rule("Bu kayıtta cihaz seçili değil");
        meters.add(t.getDevice(), LocalDate.now(), bw, color);
        log(t, "Sayaç okundu: S/B %d, renkli %d".formatted(bw, color));
    }

    /** Kapsam dışı işçilik ve parçalardan taslak fatura üretir. */
    public Invoice invoice(Long id) {
        requireModule(Modules.SATIS);
        requireOffice();
        Ticket t = find(id);
        if (t.getStatus() != Ticket.Status.COMPLETED) throw ApiException.rule("Yalnızca tamamlanan kayıt faturalanabilir");
        if (t.getInvoice() != null) throw ApiException.rule("Bu kayıt zaten faturalandı");
        List<InvoiceService.NewLine> lines = new ArrayList<>();
        BigDecimal hours = hours(logs.findByTicketIdOrderById(id));
        if (!t.isLaborCovered() && hours.signum() > 0 && t.getLaborRate().signum() > 0)
            lines.add(new InvoiceService.NewLine(null, "Servis işçiliği - " + t.getNo(), hours, "Saat", t.getLaborRate(),
                    settings.get().laborVatRate(), false));
        if (!t.isPartsCovered())
            for (TicketPart p : parts.findByTicketIdOrderById(id))
                if (p.getUnitPrice().signum() > 0)
                    lines.add(new InvoiceService.NewLine(p.getProduct(), p.getProduct().getName(), p.getQty(),
                            p.getProduct().getUnit(), p.getUnitPrice(), p.getProduct().getVatRate(), false));
        if (lines.isEmpty()) throw ApiException.rule("Faturalanacak kalem yok (garanti/sözleşme kapsamında olabilir)");
        Invoice inv = invoices.createDraft(t.getCustomer(), Invoice.Source.SERVICE, t.getNo(), lines);
        t.setInvoice(inv);
        log(t, "Fatura taslağı oluşturuldu");
        return inv;
    }

    @Transactional(readOnly = true)
    public FailureStats deviceStats(Long deviceId) {
        return FailureStats.of(tickets.findByDeviceIdAndTypeAndStatusNot(deviceId, Ticket.Type.REPAIR, Ticket.Status.CANCELLED)
                .stream().map(t -> LocalDate.ofInstant(t.getOpenedAt(), java.time.ZoneId.systemDefault())).toList());
    }

    @EventListener
    public void on(InvoiceCancelled e) {
        tickets.findByInvoiceId(e.invoiceId()).ifPresent(t -> {
            t.setInvoice(null);
            log(t, "Fatura iptal edildi, kayıt yeniden faturalanabilir");
        });
    }

    static BigDecimal hours(List<WorkLog> logs) {
        int minutes = logs.stream().mapToInt(WorkLog::getMinutes).sum();
        return BigDecimal.valueOf(minutes).divide(BigDecimal.valueOf(60), 3, RoundingMode.HALF_UP);
    }

    private Ticket editable(Long id) {
        Ticket t = find(id);
        if (t.getStatus().isClosed()) throw ApiException.rule("Kapanmış kayıt değiştirilemez");
        return t;
    }

    private void requireModule(String module) {
        if (!modules.has(module)) throw ApiException.rule("Bu modül paketinizde açık değil");
    }

    private void requireOffice() {
        if (currentUser.isTechnician()) throw ApiException.forbidden();
    }

    private void log(Ticket t, String message) {
        TicketEvent e = new TicketEvent();
        e.setTicket(t);
        e.setByUser(currentUser.get().getFullName());
        e.setMessage(message);
        events.save(e);
    }
}
