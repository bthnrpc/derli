package com.derli.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.StringReader;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.xml.sax.InputSource;

/** Toplamların ve zorunlu alanların doğruluğunu sınar; GİB şematron denetiminin yerine geçmez. */
class UblTests {
    private static final Ubl.Party SELLER = new Ubl.Party("Örnek & Oğulları Ltd", "4540536920", "Şişli", "Örnek Cad. 1", "Şişli", "İstanbul", "0212", null);

    private static Document parse(Ubl.Doc d) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new InputSource(new StringReader(Ubl.xml(d))));
    }

    private static String x(Document d, String path) throws Exception {
        return XPathFactory.newInstance().newXPath().evaluate(path, d);
    }

    private static Ubl.Line line(String net, int vat) {
        return new Ubl.Line("Kalem", BigDecimal.ONE, "Saat", new BigDecimal(net), new BigDecimal(net), vat);
    }

    @Test
    void tevkifatliFaturaToplamlariTutar() throws Exception {
        var buyer = new Ubl.Party("Ayşe Nur Yılmaz", "17291716060", null, "Ev", "Kadıköy", "İstanbul", null, null);
        Document d = parse(new Ubl.Doc("EARSIVFATURA", "DRL2026000000001", UUID.randomUUID(), LocalDate.of(2026, 1, 2), LocalDate.of(2026, 2, 1), SELLER, buyer,
                List.of(line("0.34", 20), line("0.34", 20), line("0.34", 20), line("100", 10)), new Ubl.Withholding("603", "Bakım onarım", 7), null));
        assertThat(x(d, "/Invoice/InvoiceTypeCode")).isEqualTo("TEVKIFAT");
        assertThat(x(d, "/Invoice/TaxTotal/TaxAmount")).isEqualTo("10.20");
        assertThat(x(d, "/Invoice/WithholdingTaxTotal/TaxAmount")).isEqualTo("7.14");
        assertThat(x(d, "/Invoice/LegalMonetaryTotal/PayableAmount")).isEqualTo("104.08");
        // Satırların toplamı fatura toplamını kuruşu kuruşuna verir
        assertThat(Double.parseDouble(x(d, "sum(/Invoice/InvoiceLine/TaxTotal/TaxAmount)"))).isCloseTo(10.20, org.assertj.core.api.Assertions.within(1e-9));
        assertThat(Double.parseDouble(x(d, "sum(/Invoice/InvoiceLine/WithholdingTaxTotal/TaxAmount)"))).isCloseTo(7.14, org.assertj.core.api.Assertions.within(1e-9));
        assertThat(x(d, "//AccountingCustomerParty//FamilyName")).isEqualTo("Yılmaz");
        assertThat(x(d, "//AccountingCustomerParty//ID/@schemeID")).isEqualTo("TCKN");
        assertThat(x(d, "//AccountingSupplierParty//PartyName/Name")).isEqualTo("Örnek & Oğulları Ltd");
        assertThat(x(d, "//InvoicedQuantity/@unitCode")).isEqualTo("HUR");
    }

    @Test
    void sadeSatisFaturasi() throws Exception {
        Document d = parse(new Ubl.Doc("TEMELFATURA", "DRL2026000000002", UUID.randomUUID(), LocalDate.of(2026, 1, 2), null, SELLER, SELLER, List.of(line("250", 20)), null, "not"));
        assertThat(x(d, "/Invoice/InvoiceTypeCode")).isEqualTo("SATIS");
        assertThat(x(d, "count(//WithholdingTaxTotal)")).isEqualTo("0");
        assertThat(x(d, "/Invoice/LegalMonetaryTotal/PayableAmount")).isEqualTo("300.00");
    }
}
