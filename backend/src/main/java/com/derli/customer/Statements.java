package com.derli.customer;

import com.derli.common.ApiException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Cari hesap ekstresi: seçilen tarih aralığındaki hareketler, devreden bakiye ve istenirse ödenmemiş belgeler.
 * Ekrandaki önizleme, PDF ve e-posta aynı veriyi kullanır.
 */
@Component
@RequiredArgsConstructor
public class Statements {
    private static final Map<String, String> LABEL = Map.ofEntries(Map.entry("INVOICE", "Fatura"), Map.entry("INVOICE_CANCEL", "Fatura iptali"), Map.entry("PAYMENT", "Tahsilat"),
            Map.entry("CHEQUE", "Çek / senet"), Map.entry("CHEQUE_RETURN", "Çek / senet iadesi"), Map.entry("SALE", "Cari satış"), Map.entry("SALE_CANCEL", "Satış geri alındı"),
            Map.entry("SERVICE", "Cari servis"), Map.entry("SERVICE_CANCEL", "Servis geri alındı"), Map.entry("PAYMENT_CANCEL", "Tahsilat iptali"), Map.entry("REFUND", "Para iadesi"), Map.entry("CARRY", "Devir"), Map.entry("INVOICE_RETURN", "İade faturası"), Map.entry("INVOICE_RETURN_CANCEL", "İade faturası iptali"));
    private final JdbcClient jdbc;
    private final Balances balances;

    public record Row(LocalDate date, String label, String reference, String note, BigDecimal debit, BigDecimal credit, BigDecimal balance) {}
    public record OpenDoc(String kind, String no, LocalDate date, LocalDate due, BigDecimal open) {}
    public record Statement(Long customerId, LocalDate from, LocalDate to, BigDecimal opening, List<Row> rows, BigDecimal debit, BigDecimal credit, BigDecimal closing, List<OpenDoc> open) {}

    public Statement of(long customerId, LocalDate from, LocalDate to, boolean withOpen) {
        return of(customerId, from, to, withOpen, null);
    }

    /** Bir firma grubundaki her firmanın ekstresi, firma firma ayrı. */
    public record GroupPart(Long customerId, String title, Statement statement) {}

    public List<GroupPart> ofGroup(long groupId, LocalDate from, LocalDate to, boolean withOpen) {
        record Firm(Long id, String title) {}
        return jdbc.sql("select id, title from customer where firm_group_id = :g order by tr_norm(title)").param("g", groupId).query(Firm.class).list().stream()
                .map(f -> new GroupPart(f.id(), f.title(), of(f.id(), from, to, withOpen))).toList();
    }

    /**
     * siteId verilirse yalnızca o şubenin hareketleri: şubenin belgeleri (fatura, faturasız satış, faturasız servis) ve o belgelere bağlı tahsilatlar.
     * Hareketin şubesi bağlı olduğu belgeden bulunur; belgeye bağlanmamış tahsilat hiçbir şubeye ait değildir ve şube ekstresinde yer almaz.
     */
    public Statement of(long customerId, LocalDate from, LocalDate to, boolean withOpen, Long siteId) {
        if (from != null && to != null && to.isBefore(from)) throw ApiException.rule("Bitiş tarihi başlangıçtan önce olamaz");
        record Entry(LocalDate date, String type, String method, String reference, String note, BigDecimal debit, BigDecimal credit, Long siteId) {}
        BigDecimal opening = BigDecimal.ZERO, debit = BigDecimal.ZERO, credit = BigDecimal.ZERO;
        List<Row> rows = new ArrayList<>();
        BigDecimal running = BigDecimal.ZERO;
        for (Entry e : jdbc.sql("""
                select l.entry_date as date, l.type, l.method, l.reference, l.note, l.debit, l.credit,
                       coalesce(case l.link_kind when 'INVOICE' then li.site_id when 'SALE' then ls.site_id when 'TICKET' then lt.site_id end, ri.site_id, rs.site_id, rt.site_id) as site_id
                from ledger_entry l
                left join invoice li on l.link_kind = 'INVOICE' and li.id = l.link_id
                left join sale_order ls on l.link_kind = 'SALE' and ls.id = l.link_id
                left join ticket lt on l.link_kind = 'TICKET' and lt.id = l.link_id
                left join invoice ri on l.type in ('INVOICE', 'INVOICE_CANCEL') and ri.no = l.reference
                left join sale_order rs on l.type in ('SALE', 'SALE_CANCEL') and rs.no = l.reference
                left join ticket rt on l.type in ('SERVICE', 'SERVICE_CANCEL') and rt.no = l.reference
                where l.customer_id = :c order by l.entry_date, l.id
                """).param("c", customerId).query(Entry.class).list()) {
            if (siteId != null && !siteId.equals(e.siteId())) continue;
            if (to != null && e.date().isAfter(to)) break;
            running = running.add(e.debit()).subtract(e.credit());
            if (from != null && e.date().isBefore(from)) {
                opening = running;
                continue;
            }
            debit = debit.add(e.debit());
            credit = credit.add(e.credit());
            String label = LABEL.getOrDefault(e.type(), e.type());
            // Faturasız iş satırında not işlem adının aynısıdır, ikinci kez yazılmaz
            rows.add(new Row(e.date(), e.method() == null ? label : label + ", " + e.method(), e.reference(), label.equals(e.note()) ? null : e.note(), e.debit(), e.credit(), running));
        }
        return new Statement(customerId, from, to, opening, rows, debit, credit, running, withOpen ? open(customerId, siteId) : List.of());
    }

    /** Ödenmemiş belgeler: kalan tutarı sıfırdan büyük fatura, faturasız satış ve faturasız servis. */
    private List<OpenDoc> open(long customerId, Long siteId) {
        Balances.Opens o = balances.open(customerId);
        record Doc(String kind, Long id, String no, LocalDate date, LocalDate due, Long siteId) {}
        List<OpenDoc> out = new ArrayList<>();
        for (Doc d : jdbc.sql("""
                select 'Fatura' as kind, id, no, issue_date as date, due_date as due, site_id from invoice where customer_id = :c and status = 'ISSUED'
                union all select 'Satış', id, no, order_date, order_date, site_id from sale_order where customer_id = :c and status = 'DONE' and source_kind is null
                union all select 'Servis', id, no, unbilled_on, unbilled_on, site_id from ticket where customer_id = :c and closed_unbilled
                order by 4, 3
                """).param("c", customerId).query(Doc.class).list()) {
            BigDecimal left = (d.kind().equals("Fatura") ? o.invoices() : d.kind().equals("Satış") ? o.sales() : o.tickets()).getOrDefault(d.id(), BigDecimal.ZERO);
            if (left.signum() > 0 && (siteId == null || siteId.equals(d.siteId()))) out.add(new OpenDoc(d.kind(), d.no(), d.date(), d.due(), left));
        }
        return out;
    }
}
