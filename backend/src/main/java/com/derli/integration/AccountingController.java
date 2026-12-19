package com.derli.integration;

import com.derli.common.ApiException;
import com.derli.settings.SettingsController;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Muhasebe programına aktarım. "excel": her programa veya mali müşavire verilebilecek CSV dosyaları.
 * "logo": Logo'nun XML ile veri alma biçimi; müşterinin Logo sürümünde denenip doğrulanmalıdır.
 */
@RestController
@RequestMapping("/api/accounting")
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AccountingController {
    private static final DateTimeFormatter TR = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private final JdbcClient jdbc;
    private final SettingsController settings;

    public record Preview(long sales, BigDecimal salesTotal, long purchases, BigDecimal purchasesTotal, long payments, List<Missing> missing) {}
    /** Muhasebe kodu girilmemiş kayıt. */
    public record Missing(String kind, Long id, String name) {}
    record Doc(Long id, String no, LocalDate date, LocalDate due, String code, String title, String taxNo, BigDecimal net, BigDecimal vat, BigDecimal withheld, BigDecimal total) {}
    record Line(Long docId, boolean stock, String code, String name, BigDecimal qty, String unit, BigDecimal price, int vatRate, BigDecimal net) {}
    record Pay(LocalDate date, String kind, String code, String title, String method, BigDecimal amount, String reference, String note) {}

    private static final String SALES = """
            select i.id, coalesce(e.official_no, i.no) as no, i.issue_date as date, i.due_date as due, c.accounting_code as code, c.title, c.tax_no, i.net, i.vat, i.withheld, i.payable as total
            from invoice i join customer c on c.id = i.customer_id left join einvoice e on e.invoice_id = i.id where i.status = 'ISSUED' and i.issue_date between :from and :to order by i.issue_date, i.id
            """;
    private static final String PURCHASES = """
            select p.id, p.no, p.doc_date as date, p.due_date as due, s.accounting_code as code, s.title, s.tax_no, p.net, p.vat, 0 as withheld, p.total
            from purchase p join supplier s on s.id = p.supplier_id where p.status = 'POSTED' and p.doc_date between :from and :to order by p.doc_date, p.id
            """;

    private <T> List<T> list(String sql, LocalDate from, LocalDate to, Class<T> type) {
        return jdbc.sql(sql).param("from", from).param("to", to).query(type).list();
    }

    private Map<Long, List<Line>> lines(boolean sales, LocalDate from, LocalDate to) {
        String sql = sales ? """
                select l.invoice_id as doc_id, l.product_id is not null as stock, p.accounting_code as code, l.description as name, l.qty, l.unit, l.unit_price as price, l.vat_rate, l.net
                from invoice_line l join invoice i on i.id = l.invoice_id left join product p on p.id = l.product_id where i.status = 'ISSUED' and i.issue_date between :from and :to order by l.id
                """ : """
                select l.purchase_id as doc_id, l.product_id is not null as stock, p.accounting_code as code, l.description as name, l.qty, l.unit, l.unit_price as price, l.vat_rate, l.net
                from purchase_line l join purchase u on u.id = l.purchase_id left join product p on p.id = l.product_id where u.status = 'POSTED' and u.doc_date between :from and :to order by l.id
                """;
        Map<Long, List<Line>> out = new HashMap<>();
        list(sql, from, to, Line.class).forEach(l -> out.computeIfAbsent(l.docId(), k -> new ArrayList<>()).add(l));
        return out;
    }

    private List<Pay> payments(LocalDate from, LocalDate to) {
        return list("""
                select entry_date as date, 'Tahsilat' as kind, c.accounting_code as code, c.title, l.method, l.credit as amount, l.reference, l.note
                from ledger_entry l join customer c on c.id = l.customer_id where l.type = 'PAYMENT' and entry_date between :from and :to
                union all
                select entry_date, 'Ödeme', s.accounting_code, s.title, e.method, e.debit, e.reference, e.note from supplier_entry e join supplier s on s.id = e.supplier_id
                where e.type = 'PAYMENT' and entry_date between :from and :to order by 1
                """, from, to, Pay.class);
    }

    @GetMapping("/preview")
    Preview preview(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        List<Doc> sales = list(SALES, from, to, Doc.class), buys = list(PURCHASES, from, to, Doc.class);
        List<Missing> missing = list("""
                select distinct 'CUSTOMER' as kind, c.id, c.title as name from invoice i join customer c on c.id = i.customer_id
                  where i.status = 'ISSUED' and i.issue_date between :from and :to and coalesce(c.accounting_code, '') = ''
                union select distinct 'SUPPLIER', s.id, s.title from purchase p join supplier s on s.id = p.supplier_id where p.status = 'POSTED' and p.doc_date between :from and :to and coalesce(s.accounting_code, '') = ''
                union select distinct 'PRODUCT', p.id, p.name from product p where coalesce(p.accounting_code, '') = '' and (
                  exists (select 1 from invoice_line l join invoice i on i.id = l.invoice_id where l.product_id = p.id and i.status = 'ISSUED' and i.issue_date between :from and :to) or
                  exists (select 1 from purchase_line l join purchase u on u.id = l.purchase_id where l.product_id = p.id and u.status = 'POSTED' and u.doc_date between :from and :to))
                order by 1, 3
                """, from, to, Missing.class);
        if (settings.get().serviceAccountingCode().isBlank()) missing.add(new Missing("SERVICE", null, "Hizmet kodu (Ayarlar, Satış)"));
        return new Preview(sales.size(), sum(sales), buys.size(), sum(buys), payments(from, to).size(), missing);
    }

    private static BigDecimal sum(List<Doc> docs) {
        return docs.stream().map(Doc::total).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @GetMapping("/export")
    ResponseEntity<byte[]> export(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                  @RequestParam String format) throws IOException {
        if (to.isBefore(from)) throw ApiException.rule("Bitiş tarihi başlangıçtan önce olamaz");
        Map<String, byte[]> files = new LinkedHashMap<>();
        List<Doc> sales = list(SALES, from, to, Doc.class), buys = list(PURCHASES, from, to, Doc.class);
        Map<Long, List<Line>> saleLines = lines(true, from, to), buyLines = lines(false, from, to);
        if (format.equals("excel")) {
            files.put("satis-faturalari.csv", docs(sales, saleLines));
            files.put("alis-faturalari.csv", docs(buys, buyLines));
            files.put("tahsilat-ve-odemeler.csv", csv(List.of("Tarih", "İşlem", "Cari kodu", "Cari", "Yöntem", "Tutar", "Belge", "Not"),
                    payments(from, to).stream().map(p -> Arrays.<Object>asList(p.date(), p.kind(), p.code(), p.title(), p.method(), p.amount(), p.reference(), p.note())).toList()));
        } else if (format.equals("logo")) {
            List<Missing> missing = preview(from, to).missing();
            if (!missing.isEmpty()) throw ApiException.rule("Logo aktarımı için %d kaydın muhasebe kodu eksik".formatted(missing.size()));
            files.put("logo-satis-faturalari.xml", logo("SALES_INVOICES", sales, saleLines, true));
            files.put("logo-alis-faturalari.xml", logo("PURCHASE_INVOICES", buys, buyLines, false));
        } else throw ApiException.notFound("Biçim");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (var f : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(f.getKey()));
                zip.write(f.getValue());
                zip.closeEntry();
            }
        }
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("muhasebe-%s-%s-%s.zip".formatted(format, from, to)).build().toString()).body(out.toByteArray());
    }

    private static byte[] docs(List<Doc> docs, Map<Long, List<Line>> lines) {
        List<List<Object>> rows = new ArrayList<>();
        for (Doc d : docs)
            for (Line l : lines.getOrDefault(d.id(), List.of()))
                rows.add(Arrays.asList(d.no(), d.date(), d.due(), d.code(), d.title(), d.taxNo(), l.code(), l.name(), l.qty(), l.unit(), l.price(), l.vatRate(), l.net(), d.net(), d.vat(), d.withheld(), d.total()));
        return csv(List.of("Fatura no", "Tarih", "Vade", "Cari kodu", "Cari", "Vergi no", "Stok/hizmet kodu", "Açıklama", "Miktar", "Birim", "Birim fiyat", "KDV %", "Satır tutarı",
                "Fatura matrahı", "Fatura KDV", "Tevkifat", "Fatura toplamı"), rows);
    }

    static byte[] csv(List<String> head, List<? extends List<?>> rows) {
        StringBuilder s = new StringBuilder("﻿");
        s.append(String.join(";", head)).append("\r\n");
        for (List<?> r : rows) {
            StringJoiner j = new StringJoiner(";");
            for (Object v : r) j.add(cell(v));
            s.append(j).append("\r\n");
        }
        return s.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String cell(Object v) {
        if (v == null) return "";
        if (v instanceof BigDecimal d) return d.stripTrailingZeros().toPlainString().replace('.', ',');
        if (v instanceof Number) return v.toString();
        if (v instanceof LocalDate d) return d.format(TR);
        String t = v.toString();
        // = + - @ ile başlayan metni Excel formül sanmasın
        if (t.matches("(?s)^[=+\\-@\\t].*")) t = "'" + t;
        return "\"" + t.replace("\"", "\"\"") + "\"";
    }

    private byte[] logo(String root, List<Doc> docs, Map<Long, List<Line>> lines, boolean sales) {
        String service = settings.get().serviceAccountingCode();
        try {
            StringWriter out = new StringWriter();
            XMLStreamWriter w = XMLOutputFactory.newFactory().createXMLStreamWriter(out);
            w.writeStartDocument("UTF-8", "1.0");
            w.writeStartElement(root);
            for (Doc d : docs) {
                List<Line> own = lines.getOrDefault(d.id(), List.of());
                boolean goods = own.stream().anyMatch(Line::stock);
                w.writeStartElement("INVOICE");
                w.writeAttribute("DBOP", "INS");
                // Satış: 8 toptan satış, 9 verilen hizmet. Alış: 1 mal alım, 4 alınan hizmet.
                el(w, "TYPE", sales ? goods ? "8" : "9" : goods ? "1" : "4");
                el(w, "NUMBER", "~");
                el(w, "DATE", d.date().format(TR));
                el(w, "DOC_NUMBER", d.no());
                el(w, "ARP_CODE", d.code());
                el(w, "TOTAL_DISCOUNTED", plain(d.net()));
                el(w, "TOTAL_VAT", plain(d.vat()));
                el(w, "TOTAL_NET", plain(d.net().add(d.vat())));
                w.writeStartElement("TRANSACTIONS");
                for (Line l : own) {
                    w.writeStartElement("TRANSACTION");
                    el(w, "TYPE", l.stock() ? "0" : "4");
                    el(w, "MASTER_CODE", l.stock() ? l.code() : service);
                    el(w, "QUANTITY", plain(l.qty()));
                    el(w, "PRICE", plain(l.price()));
                    el(w, "TOTAL", plain(l.net()));
                    el(w, "DESCRIPTION", l.name());
                    el(w, "VAT_RATE", String.valueOf(l.vatRate()));
                    el(w, "UNIT_CODE", l.unit().toUpperCase(Locale.of("tr")));
                    w.writeEndElement();
                }
                w.writeEndElement();
                w.writeEndElement();
            }
            w.writeEndElement();
            w.writeEndDocument();
            return out.toString().getBytes(StandardCharsets.UTF_8);
        } catch (XMLStreamException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void el(XMLStreamWriter w, String tag, String value) throws XMLStreamException {
        w.writeStartElement(tag);
        w.writeCharacters(value);
        w.writeEndElement();
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
