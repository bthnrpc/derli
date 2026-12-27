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
import jakarta.validation.constraints.Size;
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
    private final com.derli.security.Access access;
    private final SettingsController settings;
    private final Definitions definitions;
    private final Modules modules;
    private final TicketStates states;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;
    private final com.derli.customer.LedgerService ledger;
    private final com.derli.sale.SaleService sales;
    private final org.springframework.context.ApplicationEventPublisher happenings;
    /** Servis kaydının satıştaki ve faturadaki kaynak adı. */
    private static final String SOURCE = "SERVICE";

    public void setFaultGroup(Long id, Long groupId) {
        Ticket t = find(id);
        if (java.util.Objects.equals(t.getFaultGroupId(), groupId)) return;
        String name = groupId == null ? null : jdbc.sql("select name from definition where id = :i and kind = 'FAULT_GROUP'").param("i", groupId).query(String.class).optional().orElseThrow(() -> ApiException.notFound("Arıza grubu"));
        t.setFaultGroupId(groupId);
        log(t, name == null ? "Arıza grubu kaldırıldı" : "Arıza grubu: " + name);
    }

    public void setStage(Long id, Long stageId) {
        Ticket t = find(id);
        if (java.util.Objects.equals(t.getStageId(), stageId)) return;
        String name = stageId == null ? null : jdbc.sql("select name from definition where id = :i and kind = 'WORKSHOP_STAGE' and active").param("i", stageId).query(String.class).optional().orElseThrow(() -> ApiException.notFound("Atölye aşaması"));
        t.setStageId(stageId);
        log(t, name == null ? "Atölye aşaması kaldırıldı" : "Atölye aşaması: " + name);
    }

    @Transactional(readOnly = true)
    public Ticket find(Long id) {
        Ticket t = tickets.findById(id).orElseThrow(() -> ApiException.notFound("Servis kaydı"));
        com.derli.common.BranchScope.guard(t.getBranchId());
        AppUser me = currentUser.get();
        if (!access.can(com.derli.security.Access.SERVIS)) throw ApiException.forbidden();
        if (!access.has("servis.hepsi") && t.getTechnician() != null
                && !t.getTechnician().getId().equals(me.getId())) throw ApiException.forbidden();
        return t;
    }

    public Ticket open(Customer customer, Device device, Long typeId, Ticket.Priority priority, String complaint,
                       Long technicianId, Workshop w) {
        if (device != null && !device.getCustomer().getId().equals(customer.getId()))
            throw ApiException.rule("Seçilen cihaz bu müşteriye ait değil");
        Ticket t = new Ticket();
        t.setNo(numbers.next("SRV"));
        t.setCustomer(customer);
        t.setDevice(device);
        if (device != null) t.setSiteId(device.getSiteId());
        Definitions.Definition type = definitions.require(Definitions.Kind.TICKET_TYPE, typeId, "Servis türü");
        t.setTypeId(typeId);
        t.setType(Ticket.Type.valueOf(type.behavior()));
        t.setPriority(priority);
        t.setComplaint(complaint.trim());
        t.setLaborRate(settings.get().hourlyRate());
        t.setPlace(w == null || w.place() == null ? Ticket.Place.ON_SITE : w.place());
        if (w != null) intake(t, w);
        if (t.getPlace() == Ticket.Place.CARRY_IN) {
            requireItem(t);
            t.setCustody(Ticket.Custody.WORKSHOP);
            t.setReceivedAt(Instant.now());
        }
        detectCoverage(t);
        t.setStateId(states.first(Ticket.Status.OPEN).id());
        tickets.saveAndFlush(t);
        flow(t, "Kayıt açıldı");
        if (t.getCustody() == Ticket.Custody.WORKSHOP) flow(t, "Cihaz müşteriden teslim alındı");
        if (technicianId != null) assign(t.getId(), technicianId);
        happenings.publishEvent(new com.derli.common.Happened("servis.acildi", t.getId()));
        return t;
    }

    // ---- atölye

    public record Workshop(Ticket.Place place, @Size(max = 200) String itemName, @Size(max = 500) String accessories, @Size(max = 1000) String conditionNote, @Size(max = 60) String shelf,
                           LocalDate promisedOn, @Size(max = 200) String loaner, Boolean loanerReturned) {}

    private static void intake(Ticket t, Workshop w) {
        t.setItemName(clean(w.itemName()));
        t.setAccessories(clean(w.accessories()));
        t.setConditionNote(clean(w.conditionNote()));
        t.setShelf(clean(w.shelf()));
        t.setPromisedOn(w.promisedOn());
        t.setLoaner(clean(w.loaner()));
        t.setLoanerReturned(Boolean.TRUE.equals(w.loanerReturned()) && t.getLoaner() != null);
    }

    private static String clean(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static void requireItem(Ticket t) {
        if (t.getDevice() == null && t.getItemName() == null) throw ApiException.rule("Hangi cihazın geldiğini seçin veya yazın");
    }

    /** Teslim edilene kadar, kayıt kapansa da raf ve yedek cihaz bilgisi değişebilir. */
    public void workshop(Long id, Workshop w) {
        Ticket t = find(id);
        if (t.getCustody() == Ticket.Custody.DELIVERED) throw ApiException.rule("Cihaz teslim edilmiş, bilgiler değiştirilemez");
        intake(t, w);
        if (t.getCustody() != Ticket.Custody.CUSTOMER) requireItem(t);
        if (w.place() == Ticket.Place.ON_SITE && t.getCustody() != Ticket.Custody.CUSTOMER) throw ApiException.rule("Cihaz bizdeyken yerinde servise çevrilemez");
        if (w.place() != null && w.place() != t.getPlace()) {
            t.setPlace(w.place());
            log(t, switch (w.place()) {
                case ON_SITE -> "Yerinde yapılacak";
                case CARRY_IN -> "Müşteri getirecek";
                case PICKUP -> "Cihaz müşteriden alınacak";
            });
        }
    }

    /** Cihazın el değiştirmesi. note: gönderilen yer veya teslim alan kişi. */
    public void custody(Long id, Ticket.Custody to, String note) {
        Ticket t = find(id);
        Ticket.Custody from = t.getCustody();
        String who = clean(note);
        switch (to) {
            case WORKSHOP -> {
                if (from == Ticket.Custody.WORKSHOP) throw ApiException.rule("Cihaz zaten atölyede");
                if (from == Ticket.Custody.CUSTOMER && t.getStatus().isClosed()) throw ApiException.rule("Kapanmış kayda cihaz alınamaz");
                requireItem(t);
                if (t.getPlace() == Ticket.Place.ON_SITE) t.setPlace(Ticket.Place.PICKUP);
                if (from == Ticket.Custody.CUSTOMER) t.setReceivedAt(Instant.now());
                t.setDeliveredAt(null);
                t.setDeliveredTo(null);
                flow(t, switch (from) {
                    case EXTERNAL -> "Cihaz dış servisten döndü";
                    case DELIVERED -> "Teslim geri alındı, cihaz atölyede";
                    default -> "Cihaz müşteriden teslim alındı" + (who == null ? "" : ", teslim eden: " + who);
                });
            }
            case EXTERNAL -> {
                if (from != Ticket.Custody.WORKSHOP) throw ApiException.rule("Yalnızca atölyedeki cihaz dış servise gönderilir");
                if (who == null) throw ApiException.rule("Nereye gönderildiğini yazın");
                flow(t, "Dış servise gönderildi: " + who);
            }
            case DELIVERED -> {
                if (from != Ticket.Custody.WORKSHOP) throw ApiException.rule("Cihaz atölyede değil");
                if (!t.getStatus().isClosed()) throw ApiException.rule("Teslimden önce kaydı tamamlayın veya iptal edin");
                if (who == null) throw ApiException.rule("Kime teslim edildiğini yazın");
                if (t.getLoaner() != null && !t.isLoanerReturned()) throw ApiException.rule("Yedek cihaz geri alınmadı: " + t.getLoaner());
                t.setDeliveredAt(Instant.now());
                t.setDeliveredTo(who);
                flow(t, "Teslim edildi: " + who);
            }
            case CUSTOMER -> throw ApiException.rule("Teslim için \"Teslim et\" kullanın");
        }
        t.setCustody(to);
    }

    /** Onarımdan önce müşteriye bildirilen tutar ve cevabı. */
    public void quote(Long id, Ticket.Quote status, BigDecimal amount, String note) {
        requireOffice();
        Ticket t = editable(id);
        if (status != Ticket.Quote.NONE && amount == null) throw ApiException.rule("Teklif tutarını yazın");
        t.setQuoteStatus(status);
        t.setQuoteAmount(status == Ticket.Quote.NONE ? null : amount);
        t.setQuoteNote(clean(note));
        log(t, switch (status) {
            case WAITING -> "Teklif verildi: %s ₺, onay bekleniyor".formatted(amount.toPlainString());
            case APPROVED -> "Müşteri teklifi onayladı: %s ₺".formatted(amount.toPlainString());
            case REJECTED -> "Müşteri teklifi kabul etmedi";
            case NONE -> "Teklif kaldırıldı";
        });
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
        if (!access.has("servis.hepsi") && !Objects.equals(me.getId(), technicianId))
            throw ApiException.rule("Kaydı yalnızca kendi üstünüze alabilirsiniz");
        AppUser tech = technicianId == null ? null : users.findById(technicianId).filter(AppUser::isActive)
                .orElseThrow(() -> ApiException.notFound("Teknisyen"));
        t.setTechnician(tech);
        log(t, tech == null ? "Atama kaldırıldı" : "Atandı: " + tech.getFullName());
        return t;
    }

    /** Müşteriye yansıyacak işçilik: toplam ücret yazıldıysa o, yoksa saat ücreti x çalışılan süre. */
    public static BigDecimal laborNet(Ticket t, BigDecimal hours) {
        if (t.isLaborCovered()) return BigDecimal.ZERO;
        return t.getLaborFee() != null ? t.getLaborFee() : com.derli.billing.InvoiceTotals.lineNet(hours, t.getLaborRate());
    }

    public Ticket setBilling(Long id, boolean laborCovered, boolean partsCovered, BigDecimal laborRate, BigDecimal laborFee) {
        requireOffice();
        Ticket t = find(id);
        if (t.getInvoice() != null) throw ApiException.rule("Faturalanmış kayıt değiştirilemez");
        if (t.isClosedUnbilled()) throw ApiException.rule("Cari servis olarak kapatılmış kaydın ücreti değiştirilemez, önce kapatmayı geri alın");
        t.setLaborCovered(laborCovered);
        t.setPartsCovered(partsCovered);
        t.setLaborRate(laborRate);
        t.setLaborFee(laborFee);
        log(t, laborFee == null ? "Ücretlendirme güncellendi" : "Ücretlendirme güncellendi, işçilik " + laborFee.toPlainString() + " ₺");
        return t;
    }

    /** origin: cihaz bizden satın alındıysa SOLD, başka yerden alındıysa OTHER, belirtilmemişse boş. */
    public record Meter(java.time.LocalDate readOn, Long bw, Long color, String createdBy, boolean ours, String origin) {}

    /** Kaydın cihazında okunan son sayaç ve cihazın bizim (kirada) olup olmadığı; servis kaydının sayfasında gösterilir. */
    @Transactional(readOnly = true)
    public Meter lastMeter(Long id) {
        Ticket t = find(id);
        if (t.getDevice() == null) return null;
        boolean ours = "RENTED".equals(t.getDevice().getOwnership());
        String origin = t.getDevice().getOrigin();
        return jdbc.sql("select read_on, bw, color, created_by from meter_reading where device_id = :d order by id desc limit 1").param("d", t.getDevice().getId())
                .query((rs, n) -> new Meter(rs.getDate(1).toLocalDate(), rs.getLong(2), rs.getLong(3), rs.getString(4), ours, origin)).optional().orElse(new Meter(null, null, null, null, ours, origin));
    }

    /** Kaydı, aynı müşterinin başka bir kaydıyla aynı ziyarete bağlar. */
    public void joinVisit(Ticket t, Long otherId) {
        Ticket other = find(otherId);
        if (!other.getCustomer().getId().equals(t.getCustomer().getId())) throw ApiException.rule("Aynı ziyarete yalnızca aynı müşterinin kayıtları bağlanır");
        if (other.getVisitNo() == null) other.setVisitNo(other.getNo());
        t.setVisitNo(other.getVisitNo());
        log(t, "Aynı ziyaret: " + other.getNo());
    }

    /** Aynı ziyaretteki diğer kayıtlar. */
    @Transactional(readOnly = true)
    public List<Ticket> siblings(Long id) {
        Ticket t = find(id);
        if (t.getVisitNo() == null) return List.of();
        return tickets.findAllById(jdbc.sql("select id from ticket where visit_no = :v and id <> :i order by id").param("v", t.getVisitNo()).param("i", id).query(Long.class).list());
    }

    /** Sınıfa göre durum değişikliği (iptal düğmesi, fatura iptali gibi yerler): o sınıfın ilk durumuna geçer. */
    public Ticket move(Long id, Ticket.Status next, String resolution) {
        Ticket t = find(id);
        apply(t, next, resolution);
        TicketStates.State state = states.first(next);
        t.setStateId(state.id());
        flow(t, state.name());
        return t;
    }

    /** Firmanın tanımladığı duruma geçiş; yalnızca Ayarlar'da izin verilen geçişler yapılır. */
    public Ticket moveTo(Long id, long stateId, String resolution) {
        Ticket t = find(id);
        if (t.getStateId() != null && t.getStateId() == stateId) return t;
        TicketStates.State state = states.find(stateId);
        if (!state.active()) throw ApiException.rule("Bu durum kullanımdan kaldırılmış");
        if (!states.allowed(t.getStateId(), stateId)) throw ApiException.rule("Bu durumdan \"" + state.name() + "\" durumuna geçiş tanımlı değil (Ayarlar, Teknik servis)");
        if (state.category() != t.getStatus()) apply(t, state.category(), resolution);
        t.setStateId(stateId);
        flow(t, state.name());
        return t;
    }

    private void apply(Ticket t, Ticket.Status next, String resolution) {
        if (!t.getStatus().canMoveTo(next)) throw ApiException.rule("Bu durum değişikliği yapılamaz");
        if (t.getInvoice() != null) throw ApiException.rule("Faturalanmış kayıt yeniden açılamaz, önce faturayı iptal edin");
        // Cari servis olarak kapatılmış kayıt yeniden açılır ya da iptal edilirse yazılan borç geri alınır
        if (t.isClosedUnbilled()) undoUnbilled(t);
        if (next == Ticket.Status.CANCELLED && parts.existsByTicketId(t.getId()))
            throw ApiException.rule("İptal etmeden önce kullanılan parçaları çıkarın");
        if (next == Ticket.Status.COMPLETED) {
            if (resolution == null || resolution.isBlank()) throw ApiException.rule("Yapılan işlemi yazmadan kayıt kapatılamaz");
            if (t.getTechnician() == null) throw ApiException.rule("Kapatmadan önce teknisyen atanmalı");
            t.setResolution(resolution.trim());
            if (t.getType() == Ticket.Type.MAINTENANCE && t.getDevice() != null) t.getDevice().maintenanceDone(LocalDate.now());
        }
        t.setCompletedAt(next == Ticket.Status.COMPLETED ? Instant.now() : null);
        t.setStatus(next);
        if (next == Ticket.Status.COMPLETED) {
            tickets.flush();
            happenings.publishEvent(new com.derli.common.Happened("servis.tamamlandi", t.getId()));
        }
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
        if (!access.has("servis.hepsi") && !w.getUser().getId().equals(me.getId())) throw ApiException.forbidden();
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
        if (t.isClosedUnbilled()) throw ApiException.rule("Bu kayıt cari servis olarak kapatıldı. Fatura kesmek için önce cari servis kapatmasını geri alın");
        List<com.derli.sale.SaleService.SourceLine> lines = billLines(t);
        if (lines.isEmpty()) throw ApiException.rule("Faturalanacak kalem yok (garanti/sözleşme kapsamında olabilir)");
        // Servisin parası satıştan yürür: kayıt kalemlerini satışa bırakır, faturayı satış üretir. Servis fiyat, KDV ve fatura mantığını kendisi yazmaz
        long sale = sales.fromSource(SOURCE, t.getId(), t.getNo(), t.getCustomer().getId(), t.getSiteId(), lines, null);
        Invoice inv = sales.invoiceSource(sale);
        t.setInvoice(inv);
        log(t, "Fatura taslağı oluşturuldu");
        return inv;
    }

    /**
     * Aynı ziyaretteki kayıtları tek satışta ve tek faturada toplar (her cihazın kaydı ayrıdır, müşteri tek fatura ister).
     * Ziyaretin tamamlanmış, faturalanmamış ve cari servis olarak kapatılmamış kayıtları alınır; satışın kaynağı ilk kayıttır,
     * fatura hepsine bağlanır. Fatura iptal edilirse hepsi yeniden faturalanabilir olur.
     */
    public Invoice invoiceVisit(Long id) {
        requireModule(Modules.SATIS);
        requireOffice();
        Ticket t = find(id);
        if (t.getVisitNo() == null) throw ApiException.rule("Bu kayıt bir ziyarete bağlı değil");
        List<Ticket> all = tickets.findAllById(jdbc.sql("select id from ticket where visit_no = :v and customer_id = :c order by id").param("v", t.getVisitNo()).param("c", t.getCustomer().getId()).query(Long.class).list())
                .stream().filter(x -> x.getStatus() == Ticket.Status.COMPLETED && x.getInvoice() == null && !x.isClosedUnbilled()).sorted(java.util.Comparator.comparing(Ticket::getId)).toList();
        if (all.stream().noneMatch(x -> x.getId().equals(t.getId()))) throw ApiException.rule("Bu kayıt faturalanabilir durumda değil (tamamlanmamış ya da zaten faturalanmış)");
        if (all.size() < 2) throw ApiException.rule("Ziyarette birlikte faturalanacak başka tamamlanmış kayıt yok");
        List<com.derli.sale.SaleService.SourceLine> lines = new ArrayList<>();
        for (Ticket x : all)
            for (com.derli.sale.SaleService.SourceLine l : billLines(x))
                // Hangi kalemin hangi cihazın kaydından geldiği faturada görünsün
                lines.add(l.description().contains(x.getNo()) ? l : new com.derli.sale.SaleService.SourceLine(l.productId(), l.description() + " - " + x.getNo(), l.qty(), l.unit(), l.unitPrice(), l.vatRate(), l.unitCost()));
        if (lines.isEmpty()) throw ApiException.rule("Faturalanacak kalem yok (garanti/sözleşme kapsamında olabilir)");
        Ticket first = all.get(0);
        long sale = sales.fromSource(SOURCE, first.getId(), first.getNo() + " +" + (all.size() - 1), first.getCustomer().getId(), first.getSiteId(), lines, null);
        Invoice inv = sales.invoiceSource(sale);
        String nos = String.join(", ", all.stream().map(Ticket::getNo).toList());
        for (Ticket x : all) {
            x.setInvoice(inv);
            log(x, "Ziyaretin kayıtları tek faturada toplandı: " + nos);
        }
        return inv;
    }

    /** Müşteriye yansıyan kalemler: kapsam dışı işçilik ve ücretli parçalar. Parça stoktan takıldığı anda düştüğü için satış stoğa dokunmaz. */
    private List<com.derli.sale.SaleService.SourceLine> billLines(Ticket t) {
        List<com.derli.sale.SaleService.SourceLine> lines = new ArrayList<>();
        BigDecimal hours = hours(logs.findByTicketIdOrderById(t.getId()));
        int laborVat = settings.get().laborVatRate();
        if (!t.isLaborCovered() && t.getLaborFee() != null) {
            // Toplam işçilik ücreti yazılmışsa tek kalem olarak faturalanır
            if (t.getLaborFee().signum() > 0) lines.add(new com.derli.sale.SaleService.SourceLine(null, "Servis işçiliği - " + t.getNo(), BigDecimal.ONE, "Adet", t.getLaborFee(), laborVat, null));
        } else if (!t.isLaborCovered() && hours.signum() > 0 && t.getLaborRate().signum() > 0)
            lines.add(new com.derli.sale.SaleService.SourceLine(null, "Servis işçiliği - " + t.getNo(), hours, "Saat", t.getLaborRate(), laborVat, null));
        if (!t.isPartsCovered())
            for (TicketPart p : parts.findByTicketIdOrderById(t.getId()))
                if (p.getUnitPrice().signum() > 0)
                    lines.add(new com.derli.sale.SaleService.SourceLine(p.getProduct().getId(), p.getProduct().getName(), p.getQty(), p.getProduct().getUnit(), p.getUnitPrice(), p.getProduct().getVatRate(), null));
        return lines;
    }

    @Transactional(readOnly = true)
    public FailureStats deviceStats(Long deviceId) {
        return FailureStats.of(tickets.findByDeviceIdAndTypeAndStatusNot(deviceId, Ticket.Type.REPAIR, Ticket.Status.CANCELLED)
                .stream().map(t -> LocalDate.ofInstant(t.getOpenedAt(), java.time.ZoneId.systemDefault())).toList());
    }

    @EventListener
    public void on(InvoiceCancelled e) {
        tickets.findAllByInvoiceId(e.invoiceId()).forEach(t -> {
            t.setInvoice(null);
            // Faturaya bağlı girilmiş tahsilat işe taşınır: yeniden faturalanınca yeni faturaya, faturasız kapatılınca bu kayda sayılır
            int moved = ledger.relink("INVOICE", e.invoiceId(), "TICKET", t.getId());
            sales.dropSource(SOURCE, t.getId(), null);
            log(t, "Fatura iptal edildi, kayıt yeniden faturalanabilir" + (moved > 0 ? "; faturaya girilen tahsilat bu kayda bağlandı" : ""));
        });
    }

    /** Müşteriye yansıyacak KDV'siz tutar: kapsam dışı işçilik ve parçalar. */
    @Transactional(readOnly = true)
    public BigDecimal billable(Ticket t) {
        BigDecimal sum = laborNet(t, hours(logs.findByTicketIdOrderById(t.getId())));
        if (!t.isPartsCovered())
            for (TicketPart p : parts.findByTicketIdOrderById(t.getId())) sum = sum.add(com.derli.billing.InvoiceTotals.lineNet(p.getQty(), p.getUnitPrice()));
        return sum;
    }

    /**
     * Fatura kesilmeyecek tamamlanmış kayıt: KDV'siz tutar müşteriye borç yazılır (faturasız işte KDV olmaz),
     * kayıt fatura bekleyenlerden çıkar. Tutar sıfırsa (garanti, sözleşme) borç yazılmaz, kayıt yalnızca kapanır.
     */
    public Ticket closeUnbilled(Long id) {
        requireOffice();
        Ticket t = find(id);
        if (t.getStatus() != Ticket.Status.COMPLETED) throw ApiException.rule("Yalnızca tamamlanan kayıt cari servis olarak kapatılabilir");
        if (t.getInvoice() != null) throw ApiException.rule("Bu kayıt zaten faturalandı");
        if (t.isClosedUnbilled()) throw ApiException.rule("Kayıt zaten cari servis olarak kapatılmış");
        BigDecimal amount = billable(t);
        t.setClosedUnbilled(true);
        t.setUnbilledAmount(amount);
        t.setUnbilledOn(LocalDate.now());
        // Para satıştan yürür: borcu servis kaydı değil, bu kayıttan doğan satış yazar. Hareket yine "Cari servis, SRV-..." olarak görünür
        if (amount.signum() > 0) sales.fromSource(SOURCE, t.getId(), t.getNo(), t.getCustomer().getId(), t.getSiteId(), billLines(t), "Cari servis");
        flow(t, amount.signum() > 0 ? "Cari servis olarak kapatıldı, müşteriye %s ₺ borç yazıldı".formatted(new java.text.DecimalFormat("#,##0.00", new java.text.DecimalFormatSymbols(new java.util.Locale("tr", "TR"))).format(amount)) : "Cari servis olarak kapatıldı");
        return t;
    }

    /** Cari servis kapatmasını geri alır; sonradan fatura kesilecekse kullanılır. */
    public Ticket reopenBilling(Long id) {
        requireOffice();
        Ticket t = find(id);
        if (!t.isClosedUnbilled()) throw ApiException.rule("Bu kayıt cari servis olarak kapatılmamış");
        undoUnbilled(t);
        flow(t, "Cari servis kapatması geri alındı");
        return t;
    }

    private void undoUnbilled(Ticket t) {
        // Borcu satış yazdıysa satış geri alır; satışı olmayan eski kayıtlarda borcu servis kaydı yazmıştı, o da burada geri alınır
        boolean bySale = sales.dropSource(SOURCE, t.getId(), "Cari servis geri alındı");
        if (!bySale && t.getUnbilledAmount() != null && t.getUnbilledAmount().signum() > 0)
            ledger.credit(t.getCustomer(), com.derli.customer.LedgerEntry.Type.SERVICE_CANCEL, LocalDate.now(), t.getUnbilledAmount(), t.getNo(), "Cari servis geri alındı");
        t.setClosedUnbilled(false);
        t.setUnbilledAmount(null);
        t.setUnbilledOn(null);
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
        if (!modules.has(module)) throw ApiException.rule("Bu uygulama paketinizde açık değil");
    }

    private void requireOffice() {
        access.require("servis.ucret");
    }

    /** Kaydın geçmişine not düşer (planlama gibi, kaydın durumunu değiştirmeyen adımlar). */
    public void note(Long id, String message) {
        log(find(id), message);
    }

    private void log(Ticket t, String message) {
        write(t, message, false);
    }

    /** Kaydın durumunu ya da cihazın yerini değiştiren adım; Akış sekmesinde de görünür. */
    private void flow(Ticket t, String message) {
        write(t, message, true);
    }

    private void write(Ticket t, String message, boolean flow) {
        TicketEvent e = new TicketEvent();
        e.setFlow(flow);
        e.setTicket(t);
        e.setByUser(currentUser.get().getFullName());
        e.setMessage(message);
        events.save(e);
    }
}
