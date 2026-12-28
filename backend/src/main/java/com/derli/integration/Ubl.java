package com.derli.integration;

import com.derli.billing.InvoiceTotals;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

/**
 * UBL-TR 1.2 fatura belgesi (GİB e-Fatura / e-Arşiv biçimi). Tevkifat varsa belge türü TEVKIFAT olur ve her satıra
 * tevkifat toplamı yazılır. Kuruş farkı çıkmaması için satır KDV'leri, faturanın oran bazındaki KDV'sine dağıtılır.
 */
public final class Ubl {
    static final String CAC = "urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2";
    static final String CBC = "urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2";
    private static final Map<String, String> UNITS = Map.of("adet", "C62", "saat", "HUR", "gün", "DAY", "ay", "MON", "metre", "MTR", "kilogram", "KGM", "kutu", "BX", "litre", "LTR", "paket", "PK");

    private Ubl() {}

    public record Party(String name, String taxNo, String taxOffice, String address, String district, String city, String phone, String email) {}
    public record Line(String name, BigDecimal qty, String unit, BigDecimal unitPrice, BigDecimal net, int vatRate) {}
    public record Withholding(String code, String name, int tenths) {}
    public record Doc(String profile, String no, UUID uuid, LocalDate date, LocalDate due, Party seller, Party buyer, List<Line> lines, Withholding withholding, String note) {}

    public static String xml(Doc d) {
        try {
            StringWriter out = new StringWriter();
            XMLStreamWriter w = XMLOutputFactory.newFactory().createXMLStreamWriter(out);
            w.writeStartDocument("UTF-8", "1.0");
            w.writeStartElement("Invoice");
            w.writeDefaultNamespace("urn:oasis:names:specification:ubl:schema:xsd:Invoice-2");
            w.writeNamespace("cac", CAC);
            w.writeNamespace("cbc", CBC);
            new Writer(w).invoice(d);
            w.writeEndElement();
            w.writeEndDocument();
            return out.toString();
        } catch (XMLStreamException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Taşıyan: ya sürücü (ad, soyad, TC no) ve plaka, ya da taşıyıcı firma (unvan, vergi no). */
    public record Carrier(String plate, String driverName, String driverSurname, String driverIdNo, String carrierTitle, String carrierTaxNo) {}
    public record DespatchLine(String name, BigDecimal qty, String unit) {}
    public record Despatch(String no, UUID uuid, LocalDate date, java.time.LocalTime time, Party seller, Party buyer, String deliveryAddress, Carrier carrier, List<DespatchLine> lines, String note) {}

    /**
     * e-İrsaliye (UBL-TR DespatchAdvice, temel irsaliye, sevk). İmzayı entegratör ekler.
     * Gelir İdaresi'nin şemasına karşı doğrulanmadı; ilk gönderim entegratörün deneme ortamında yapılmalı.
     */
    public static String despatch(Despatch d) {
        try {
            StringWriter out = new StringWriter();
            XMLStreamWriter w = XMLOutputFactory.newFactory().createXMLStreamWriter(out);
            w.writeStartDocument("UTF-8", "1.0");
            w.writeStartElement("DespatchAdvice");
            w.writeDefaultNamespace("urn:oasis:names:specification:ubl:schema:xsd:DespatchAdvice-2");
            w.writeNamespace("cac", CAC);
            w.writeNamespace("cbc", CBC);
            new Writer(w).despatch(d);
            w.writeEndElement();
            w.writeEndDocument();
            return out.toString();
        } catch (XMLStreamException e) {
            throw new IllegalStateException(e);
        }
    }

    private record Writer(XMLStreamWriter w) {
        void despatch(Despatch d) throws XMLStreamException {
            text("UBLVersionID", "2.1");
            text("CustomizationID", "TR1.2.1");
            text("ProfileID", "TEMELIRSALIYE");
            text("ID", d.no());
            text("CopyIndicator", "false");
            text("UUID", d.uuid().toString());
            text("IssueDate", d.date().toString());
            text("IssueTime", d.time().withNano(0).format(java.time.format.DateTimeFormatter.ISO_LOCAL_TIME));
            text("DespatchAdviceTypeCode", "SEVK");
            if (d.note() != null && !d.note().isBlank()) text("Note", d.note());
            text("LineCountNumeric", String.valueOf(d.lines().size()));
            party("DespatchSupplierParty", d.seller());
            party("DeliveryCustomerParty", d.buyer());
            open("Shipment");
            text("ID", "1");
            open("GoodsItem");
            amount("ValueAmount", BigDecimal.ZERO);
            close();
            Carrier c = d.carrier();
            if (present(c.plate()) || present(c.driverIdNo())) {
                open("ShipmentStage");
                if (present(c.plate())) {
                    open("TransportMeans");
                    open("RoadTransport");
                    start("LicensePlateID");
                    w.writeAttribute("schemeID", "PLAKA");
                    w.writeCharacters(c.plate().replace(" ", "").toUpperCase(Locale.ROOT));
                    w.writeEndElement();
                    close();
                    close();
                }
                if (present(c.driverIdNo())) {
                    open("DriverPerson");
                    text("FirstName", c.driverName());
                    text("FamilyName", c.driverSurname());
                    text("Title", "Şoför");
                    text("NationalityID", c.driverIdNo());
                    close();
                }
                close();
            }
            open("Delivery");
            open("DeliveryAddress");
            text("StreetName", present(d.deliveryAddress()) ? d.deliveryAddress() : d.buyer().address());
            text("CitySubdivisionName", d.buyer().district());
            text("CityName", d.buyer().city());
            open("Country");
            text("Name", "Türkiye");
            close();
            close();
            if (present(c.carrierTaxNo())) {
                open("CarrierParty");
                open("PartyIdentification");
                start("ID");
                w.writeAttribute("schemeID", c.carrierTaxNo().length() == 11 ? "TCKN" : "VKN");
                w.writeCharacters(c.carrierTaxNo());
                w.writeEndElement();
                close();
                open("PartyName");
                text("Name", c.carrierTitle());
                close();
                open("PostalAddress");
                text("CitySubdivisionName", d.seller().district());
                text("CityName", d.seller().city());
                open("Country");
                text("Name", "Türkiye");
                close();
                close();
                close();
            }
            open("Despatch");
            text("ActualDespatchDate", d.date().toString());
            text("ActualDespatchTime", d.time().withNano(0).format(java.time.format.DateTimeFormatter.ISO_LOCAL_TIME));
            close();
            close();
            close();
            for (int i = 0; i < d.lines().size(); i++) {
                DespatchLine l = d.lines().get(i);
                open("DespatchLine");
                text("ID", String.valueOf(i + 1));
                start("DeliveredQuantity");
                w.writeAttribute("unitCode", UNITS.getOrDefault(l.unit().toLowerCase(Locale.of("tr")), "C62"));
                w.writeCharacters(l.qty().stripTrailingZeros().toPlainString());
                w.writeEndElement();
                open("OrderLineReference");
                text("LineID", String.valueOf(i + 1));
                close();
                open("Item");
                text("Name", l.name());
                close();
                close();
            }
        }

        void invoice(Doc d) throws XMLStreamException {
            text("UBLVersionID", "2.1");
            text("CustomizationID", "TR1.2");
            text("ProfileID", d.profile());
            text("ID", d.no());
            text("CopyIndicator", "false");
            text("UUID", d.uuid().toString());
            text("IssueDate", d.date().toString());
            text("InvoiceTypeCode", d.withholding() == null ? "SATIS" : "TEVKIFAT");
            if (d.note() != null && !d.note().isBlank()) text("Note", d.note());
            text("DocumentCurrencyCode", "TRY");
            text("LineCountNumeric", String.valueOf(d.lines().size()));
            if (d.profile().equals("EARSIVFATURA")) {
                open("AdditionalDocumentReference");
                text("ID", "ELEKTRONIK");
                text("IssueDate", d.date().toString());
                text("DocumentTypeCode", "SEND_TYPE");
                close();
            }
            party("AccountingSupplierParty", d.seller());
            party("AccountingCustomerParty", d.buyer());
            if (d.due() != null) {
                open("PaymentMeans");
                text("PaymentMeansCode", "1");
                text("PaymentDueDate", d.due().toString());
                close();
            }
            int tenths = d.withholding() == null ? 0 : d.withholding().tenths();
            InvoiceTotals t = InvoiceTotals.of(d.lines().stream().map(l -> new InvoiceTotals.Line(l.net(), l.vatRate())).toList(), tenths);
            SortedMap<Integer, BigDecimal> base = new TreeMap<>();
            d.lines().forEach(l -> base.merge(l.vatRate(), l.net(), BigDecimal::add));
            SortedMap<Integer, BigDecimal> vat = new TreeMap<>();
            base.forEach((r, b) -> vat.put(r, percent(b, r)));

            open("TaxTotal");
            amount("TaxAmount", t.vat());
            for (int r : base.keySet()) vatSubtotal(base.get(r), vat.get(r), r);
            close();
            if (d.withholding() != null) withholding(d.withholding(), t.vat(), t.withheld());
            open("LegalMonetaryTotal");
            amount("LineExtensionAmount", t.net());
            amount("TaxExclusiveAmount", t.net());
            amount("TaxInclusiveAmount", t.net().add(t.vat()));
            amount("PayableAmount", t.payable());
            close();

            List<BigDecimal> lineVat = spread(d.lines(), vat);
            List<BigDecimal> lineWithheld = d.withholding() == null ? List.of() : spreadTotal(lineVat, t.withheld(), tenths);
            for (int i = 0; i < d.lines().size(); i++) {
                Line l = d.lines().get(i);
                open("InvoiceLine");
                text("ID", String.valueOf(i + 1));
                start("InvoicedQuantity");
                w.writeAttribute("unitCode", UNITS.getOrDefault(l.unit().toLowerCase(Locale.of("tr")), "C62"));
                w.writeCharacters(l.qty().stripTrailingZeros().toPlainString());
                w.writeEndElement();
                amount("LineExtensionAmount", l.net());
                open("TaxTotal");
                amount("TaxAmount", lineVat.get(i));
                vatSubtotal(l.net(), lineVat.get(i), l.vatRate());
                close();
                if (d.withholding() != null) withholding(d.withholding(), lineVat.get(i), lineWithheld.get(i));
                open("Item");
                text("Name", l.name());
                close();
                open("Price");
                start("PriceAmount");
                w.writeAttribute("currencyID", "TRY");
                w.writeCharacters(l.unitPrice().stripTrailingZeros().toPlainString());
                w.writeEndElement();
                close();
                close();
            }
        }

        private void party(String tag, Party p) throws XMLStreamException {
            boolean person = p.taxNo().length() == 11;
            open(tag);
            open("Party");
            open("PartyIdentification");
            start("ID");
            w.writeAttribute("schemeID", person ? "TCKN" : "VKN");
            w.writeCharacters(p.taxNo());
            w.writeEndElement();
            close();
            if (!person) {
                open("PartyName");
                text("Name", p.name());
                close();
            }
            open("PostalAddress");
            text("StreetName", p.address());
            text("CitySubdivisionName", p.district());
            text("CityName", p.city());
            open("Country");
            text("IdentificationCode", "TR");
            text("Name", "Türkiye");
            close();
            close();
            if (p.taxOffice() != null && !p.taxOffice().isBlank()) {
                open("PartyTaxScheme");
                open("TaxScheme");
                text("Name", p.taxOffice());
                close();
                close();
            }
            if (present(p.phone()) || present(p.email())) {
                open("Contact");
                if (present(p.phone())) text("Telephone", p.phone());
                if (present(p.email())) text("ElectronicMail", p.email());
                close();
            }
            if (person) {
                String name = p.name().trim();
                int cut = name.lastIndexOf(' ');
                open("Person");
                text("FirstName", cut < 0 ? name : name.substring(0, cut));
                text("FamilyName", cut < 0 ? name : name.substring(cut + 1));
                close();
            }
            close();
            close();
        }

        private void vatSubtotal(BigDecimal base, BigDecimal vat, int rate) throws XMLStreamException {
            open("TaxSubtotal");
            amount("TaxableAmount", base);
            amount("TaxAmount", vat);
            text("Percent", String.valueOf(rate));
            scheme("KDV", "0015");
            close();
        }

        private void withholding(Withholding h, BigDecimal vat, BigDecimal withheld) throws XMLStreamException {
            open("WithholdingTaxTotal");
            amount("TaxAmount", withheld);
            open("TaxSubtotal");
            amount("TaxableAmount", vat);
            amount("TaxAmount", withheld);
            text("Percent", String.valueOf(h.tenths() * 10));
            scheme(h.name(), h.code());
            close();
            close();
        }

        private void scheme(String name, String code) throws XMLStreamException {
            open("TaxCategory");
            open("TaxScheme");
            text("Name", name);
            text("TaxTypeCode", code);
            close();
            close();
        }

        private void open(String tag) throws XMLStreamException {
            w.writeStartElement("cac", tag, CAC);
        }

        private void start(String tag) throws XMLStreamException {
            w.writeStartElement("cbc", tag, CBC);
        }

        private void close() throws XMLStreamException {
            w.writeEndElement();
        }

        private void text(String tag, String value) throws XMLStreamException {
            start(tag);
            w.writeCharacters(value);
            w.writeEndElement();
        }

        private void amount(String tag, BigDecimal v) throws XMLStreamException {
            start(tag);
            w.writeAttribute("currencyID", "TRY");
            w.writeCharacters(v.setScale(2, RoundingMode.HALF_UP).toPlainString());
            w.writeEndElement();
        }
    }

    private static boolean present(String s) {
        return s != null && !s.isBlank();
    }

    private static BigDecimal percent(BigDecimal base, int rate) {
        return base.multiply(BigDecimal.valueOf(rate)).movePointLeft(2).setScale(2, RoundingMode.HALF_UP);
    }

    /** Aynı orandaki satırların KDV'si, faturadaki toplamı tutsun diye kalan kuruş son satıra yazılır. */
    private static List<BigDecimal> spread(List<Line> lines, Map<Integer, BigDecimal> totals) {
        Map<Integer, BigDecimal> left = new HashMap<>(totals);
        Map<Integer, Integer> last = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) last.put(lines.get(i).vatRate(), i);
        List<BigDecimal> out = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            int r = lines.get(i).vatRate();
            BigDecimal v = last.get(r) == i ? left.get(r) : percent(lines.get(i).net(), r).min(left.get(r));
            left.merge(r, v.negate(), BigDecimal::add);
            out.add(v);
        }
        return out;
    }

    private static List<BigDecimal> spreadTotal(List<BigDecimal> vat, BigDecimal total, int tenths) {
        List<BigDecimal> out = new ArrayList<>();
        BigDecimal left = total;
        for (int i = 0; i < vat.size(); i++) {
            BigDecimal v = i == vat.size() - 1 ? left : vat.get(i).multiply(BigDecimal.valueOf(tenths)).movePointLeft(1).setScale(2, RoundingMode.HALF_UP).min(left);
            left = left.subtract(v);
            out.add(v);
        }
        return out;
    }
}
