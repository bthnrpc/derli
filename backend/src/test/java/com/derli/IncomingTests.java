package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;

/** Firma başına e-Fatura bağlantısı, gelen faturanın alışa çevrilmesi ve mali müşavir paketi. */
class IncomingTests extends Api {
    private String ubl(String uuid, String no, String taxNo, String item) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <Invoice xmlns="urn:oasis:names:specification:ubl:schema:xsd:Invoice-2" xmlns:cac="urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2" xmlns:cbc="urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2">
                  <cbc:ProfileID>TICARIFATURA</cbc:ProfileID><cbc:ID>%s</cbc:ID><cbc:UUID>%s</cbc:UUID><cbc:IssueDate>%s</cbc:IssueDate><cbc:DocumentCurrencyCode>TRY</cbc:DocumentCurrencyCode>
                  <cac:AccountingSupplierParty><cac:Party>
                    <cac:PartyIdentification><cbc:ID schemeID="VKN">%s</cbc:ID></cac:PartyIdentification>
                    <cac:PartyName><cbc:Name>Kırtasiye Toptan A.Ş.</cbc:Name></cac:PartyName>
                    <cac:PostalAddress><cbc:StreetName>Sanayi Cad.</cbc:StreetName><cbc:BuildingNumber>4</cbc:BuildingNumber><cbc:CitySubdivisionName>Ostim</cbc:CitySubdivisionName><cbc:CityName>Ankara</cbc:CityName></cac:PostalAddress>
                    <cac:PartyTaxScheme><cac:TaxScheme><cbc:Name>Ostim</cbc:Name></cac:TaxScheme></cac:PartyTaxScheme>
                    <cac:Contact><cbc:Telephone>0312 000 00 00</cbc:Telephone><cbc:ElectronicMail>satis@ornek.test</cbc:ElectronicMail></cac:Contact>
                  </cac:Party></cac:AccountingSupplierParty>
                  <cac:AccountingCustomerParty><cac:Party><cac:PartyIdentification><cbc:ID schemeID="VKN">1111111111</cbc:ID></cac:PartyIdentification><cac:PartyName><cbc:Name>Biz</cbc:Name></cac:PartyName></cac:Party></cac:AccountingCustomerParty>
                  <cac:PaymentMeans><cbc:PaymentMeansCode>1</cbc:PaymentMeansCode><cbc:PaymentDueDate>%s</cbc:PaymentDueDate></cac:PaymentMeans>
                  <cac:TaxTotal><cbc:TaxAmount currencyID="TRY">190.00</cbc:TaxAmount></cac:TaxTotal>
                  <cac:LegalMonetaryTotal><cbc:LineExtensionAmount currencyID="TRY">950.00</cbc:LineExtensionAmount><cbc:TaxExclusiveAmount currencyID="TRY">950.00</cbc:TaxExclusiveAmount><cbc:TaxInclusiveAmount currencyID="TRY">1140.00</cbc:TaxInclusiveAmount><cbc:PayableAmount currencyID="TRY">1140.00</cbc:PayableAmount></cac:LegalMonetaryTotal>
                  <cac:InvoiceLine><cbc:ID>1</cbc:ID><cbc:InvoicedQuantity unitCode="C62">10</cbc:InvoicedQuantity><cbc:LineExtensionAmount currencyID="TRY">900.00</cbc:LineExtensionAmount>
                    <cac:TaxTotal><cbc:TaxAmount currencyID="TRY">180.00</cbc:TaxAmount><cac:TaxSubtotal><cbc:TaxableAmount currencyID="TRY">900.00</cbc:TaxableAmount><cbc:TaxAmount currencyID="TRY">180.00</cbc:TaxAmount><cbc:Percent>20</cbc:Percent></cac:TaxSubtotal></cac:TaxTotal>
                    <cac:Item><cbc:Name>%s</cbc:Name></cac:Item><cac:Price><cbc:PriceAmount currencyID="TRY">100.00</cbc:PriceAmount></cac:Price></cac:InvoiceLine>
                  <cac:InvoiceLine><cbc:ID>2</cbc:ID><cbc:InvoicedQuantity unitCode="C62">1</cbc:InvoicedQuantity><cbc:LineExtensionAmount currencyID="TRY">50.00</cbc:LineExtensionAmount>
                    <cac:TaxTotal><cbc:TaxAmount currencyID="TRY">10.00</cbc:TaxAmount><cac:TaxSubtotal><cbc:Percent>20</cbc:Percent></cac:TaxSubtotal></cac:TaxTotal>
                    <cac:Item><cbc:Name>Nakliye</cbc:Name></cac:Item><cac:Price><cbc:PriceAmount currencyID="TRY">50.00</cbc:PriceAmount></cac:Price></cac:InvoiceLine>
                </Invoice>
                """.formatted(no, uuid, today, taxNo, today, item);
    }

    private MockHttpServletResponse upload(String name, byte[] bytes) throws Exception {
        return mvc.perform(multipart("/api/incoming/upload").file(new MockMultipartFile("file", name, "text/xml", bytes)).with(user("admin").roles("ADMIN")).with(csrf())).andReturn().getResponse();
    }

    @Test
    void gelenFaturaAlisaCevrilirVeKalemEslemesiHatirlanir() throws Exception {
        String taxNo = "90000" + n + "1", item = "A4 Kağıt 80 gr " + n;
        String first = ubl("uuid-a-" + n, "KRT2026" + n + "01", taxNo, item);
        MockHttpServletResponse up = upload("fatura.xml", first.getBytes(StandardCharsets.UTF_8));
        assertThat(up.getStatus()).as(up.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        assertThat(num(up.getContentAsString(StandardCharsets.UTF_8), "$.added")).isEqualTo(1);
        // Aynı belge ikinci kez alınmaz
        assertThat(num(upload("fatura.xml", first.getBytes(StandardCharsets.UTF_8)).getContentAsString(StandardCharsets.UTF_8), "$.known")).isEqualTo(1);
        assertThat(upload("bos.xml", "<a/>".getBytes()).getStatus()).as("fatura olmayan dosya").isEqualTo(422);
        assertThat(upload("kotu.xml", "<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><Invoice>&e;</Invoice>".getBytes()).getStatus()).as("dış varlık okunmaz").isEqualTo(422);

        long id = jdbc.sql("select id from incoming_invoice where uuid = :u").param("u", "uuid-a-" + n).query(Long.class).single();
        String d = ok(get("/api/incoming/" + id), null);
        assertThat(JsonPath.<String>read(d, "$.invoice.supplierTaxNo")).isEqualTo(taxNo);
        assertThat(JsonPath.<Object>read(d, "$.invoice.supplierId")).as("tedarikçi kartı henüz yok").isNull();
        assertThat(dbl(d, "$.invoice.total")).isEqualTo(1140);
        assertThat(dbl(d, "$.net")).isEqualTo(950);
        assertThat(dbl(d, "$.vat")).isEqualTo(190);
        assertThat(JsonPath.<String>read(d, "$.lines[0].description")).isEqualTo(item);
        assertThat(dbl(d, "$.lines[0].unitPrice")).as("iskontolu satırda birim fiyat net tutardan").isEqualTo(90);
        assertThat(JsonPath.<Integer>read(d, "$.lines[0].vatRate")).isEqualTo(20);
        assertThat(JsonPath.<String>read(d, "$.supplier.city")).isEqualTo("Ankara");

        // Tedarikçi kartı faturadan açılır
        long supplier = num(ok(post("/api/incoming/" + id + "/supplier"), null), "$.supplierId");
        assertThat(JsonPath.<String>read(ok(get("/api/suppliers/" + supplier), null), "$.title")).isEqualTo("Kırtasiye Toptan A.Ş.");

        // Alış normal alış ucuyla girilir; fatura alışa bağlanır ve kalem eşlemesi hatırlanır
        long product = product("KGT", 150);
        long purchase = num(ok(post("/api/purchases"), "{\"supplierId\":" + supplier + ",\"no\":\"KRT2026" + n + "01\",\"docDate\":\"" + today + "\",\"lines\":[{\"productId\":" + product
                + ",\"qty\":10,\"unitPrice\":90,\"vatRate\":20,\"useKind\":\"STOCK\"},{\"description\":\"Nakliye\",\"qty\":1,\"unitPrice\":50,\"vatRate\":20,\"useKind\":\"CONSUME\"}]}"), "$.purchase.id");
        ok(post("/api/incoming/" + id + "/done"), "{\"purchaseId\":" + purchase + ",\"lines\":[{\"name\":\"" + item + "\",\"productId\":" + product + "}]}");
        assertThat(stock(product)).isEqualTo(10);
        assertThat(JsonPath.<String>read(ok(get("/api/incoming/" + id), null), "$.invoice.status")).isEqualTo("DONE");
        assertThat(JsonPath.<List<Integer>>read(ok(get("/api/incoming?status=DONE"), null), "$[*].id")).contains((int) id);

        // Aynı tedarikçinin sonraki faturası: tedarikçi vergi numarasından, kalem eşlemeden kendiliğinden gelir
        upload("ikinci.xml", ubl("uuid-b-" + n, "KRT2026" + n + "02", taxNo, item).getBytes(StandardCharsets.UTF_8));
        long second = jdbc.sql("select id from incoming_invoice where uuid = :u").param("u", "uuid-b-" + n).query(Long.class).single();
        String again = ok(get("/api/incoming/" + second), null);
        assertThat(num(again, "$.invoice.supplierId")).isEqualTo(supplier);
        assertThat(num(again, "$.lines[0].productId")).isEqualTo(product);
        assertThat(JsonPath.<Object>read(again, "$.lines[1].productId")).isNull();
        assertThat(JsonPath.<Object>read(again, "$.duplicatePurchaseId")).isNull();

        // Elle girilmiş aynı numaralı alış varsa gösterilir
        upload("ucuncu.xml", ubl("uuid-c-" + n, "KRT2026" + n + "01", taxNo, item).getBytes(StandardCharsets.UTF_8));
        long third = jdbc.sql("select id from incoming_invoice where uuid = :u").param("u", "uuid-c-" + n).query(Long.class).single();
        assertThat(num(ok(get("/api/incoming/" + third), null), "$.duplicatePurchaseId")).isEqualTo(purchase);
        ok(post("/api/incoming/" + third + "/ignore"), null);
        assertThat(send(post("/api/incoming/" + third + "/ignore"), null).getStatus()).isEqualTo(422);
        ok(post("/api/incoming/" + third + "/restore"), null);

        // Açık sipariş faturayla eşleşir: ürünü bekleyen sipariş bulunur, alış o siparişe sayılır
        long order = num(ok(post("/api/purchase-orders"), "{\"supplierId\":" + supplier + ",\"lines\":[{\"productId\":" + product + ",\"qty\":10,\"unitPrice\":90,\"vatRate\":20}]}"), "$.order.id");
        ok(post("/api/purchase-orders/" + order + "/send"), null);
        assertThat(num(ok(get("/api/incoming/" + second), null), "$.orderId")).isEqualTo(order);
        long linked = num(ok(post("/api/purchases"), "{\"supplierId\":" + supplier + ",\"no\":\"KRT2026" + n + "02\",\"docDate\":\"" + today + "\",\"orderId\":" + order + ",\"lines\":[{\"productId\":" + product
                + ",\"qty\":10,\"unitPrice\":90,\"vatRate\":20,\"useKind\":\"STOCK\"}]}"), "$.purchase.id");
        ok(post("/api/incoming/" + second + "/done"), "{\"purchaseId\":" + linked + "}");
        assertThat(JsonPath.<String>read(ok(get("/api/purchase-orders/" + order), null), "$.order.status")).isEqualTo("RECEIVED");
        // Alış iptal edilince fatura kendiliğinden bekleyenlere döner
        ok(post("/api/purchases/" + linked + "/cancel"), null);
        String back = ok(get("/api/incoming/" + second), null);
        assertThat(JsonPath.<String>read(back, "$.invoice.status")).isEqualTo("NEW");
        assertThat(JsonPath.<Object>read(back, "$.invoice.purchaseId")).isNull();

        // Satınalma yetkisi olmayan göremez
        assertThat(mvc.perform(get("/api/incoming").with(user("kimse").roles("USER"))).andReturn().getResponse().getStatus()).isIn(401, 403);
    }

    @Test
    void firmaKendiEntegratorunuGirerSifreDonmez() throws Exception {
        assertThat(send(put("/api/einvoice/config"), "{\"provider\":\"olmayan\",\"secret\":\"x\"}").getStatus()).isEqualTo(422);
        String saved = ok(put("/api/einvoice/config"), "{\"provider\":\"edm\",\"username\":\"servis-kullanici\",\"secret\":\"cok-gizli-sifre\",\"senderAlias\":\"urn:mail:defaultgb@ornek.test\",\"test\":true}");
        assertThat(saved).doesNotContain("cok-gizli-sifre");
        assertThat(JsonPath.<Boolean>read(saved, "$.hasSecret")).isTrue();
        assertThat(JsonPath.<List<String>>read(saved, "$.kinds[*].key")).contains("edm", "uyumsoft", "nilvera");
        assertThat(new String(jdbc.sql("select secret from einvoice_config").query(byte[].class).single(), StandardCharsets.ISO_8859_1)).as("şifre açık saklanmaz").doesNotContain("cok-gizli-sifre");
        // Şifre boş gönderilirse kayıtlı şifre durur; entegratör değişirse eski şifre silinir
        assertThat(JsonPath.<Boolean>read(ok(put("/api/einvoice/config"), "{\"provider\":\"edm\",\"username\":\"baska\",\"test\":false}"), "$.hasSecret")).isTrue();
        assertThat(JsonPath.<Boolean>read(ok(put("/api/einvoice/config"), "{\"provider\":\"nilvera\"}"), "$.hasSecret")).isFalse();
        // Bağlantı yokken gelen faturalar çekilemez, anlaşılır cevap döner
        ok(put("/api/einvoice/config"), "{\"provider\":null}");
        assertThat(send(post("/api/incoming/fetch"), null).getStatus()).isEqualTo(422);
        // Bağlantı ayarını yalnız yönetici görür
        assertThat(mvc.perform(get("/api/einvoice/config").with(user("ofis").roles("USER"))).andReturn().getResponse().getStatus()).isEqualTo(403);
    }

    /** EDM bağlantısı taklit sunucuyla: oturum açılır, oturum numarası sonraki isteğin başlığında gider, gelen fatura base64'ten çözülüp bekleyenlere düşer. */
    @Test
    void edmBaglantisiGelenFaturayiCeker() throws Exception {
        List<String> seen = new java.util.concurrent.CopyOnWriteArrayList<>();
        String doc = ubl("uuid-edm-" + n, "EDM2026" + n + "01", "90001" + n + "1", "Toner " + n);
        var fake = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("localhost", 18734), 0);
        fake.createContext("/edm", x -> {
            String action = x.getRequestHeaders().getFirst("SOAPAction").replace("\"", ""), body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seen.add(action + " " + body);
            String answer = switch (action) {
                case "LoginRequest" -> body.contains("<PASSWORD xmlns=\"\">dogru-sifre</PASSWORD>") ? "<LoginResponse xmlns=\"http://tempuri.org/\"><SESSION_ID xmlns=\"\">oturum-77</SESSION_ID></LoginResponse>"
                        : "<s:Fault><faultcode>s:Client</faultcode><faultstring>Kullanıcı adı ya da şifre hatalı</faultstring></s:Fault>";
                case "CheckUserRequest" -> "<CheckUserResponse xmlns=\"http://tempuri.org/\"><USER xmlns=\"\"><IDENTIFIER>1</IDENTIFIER><ALIAS>urn:mail:defaultpk@ornek.test</ALIAS></USER></CheckUserResponse>";
                case "GetInvoiceRequest" -> "<GetInvoiceResponse xmlns=\"http://tempuri.org/\"><INVOICE xmlns=\"\" UUID=\"uuid-edm-" + n + "\" ID=\"EDM\"><CONTENT>"
                        + java.util.Base64.getEncoder().encodeToString(doc.getBytes(StandardCharsets.UTF_8)) + "</CONTENT></INVOICE></GetInvoiceResponse>";
                default -> "<s:Fault><faultstring>bilinmeyen</faultstring></s:Fault>";
            };
            byte[] out = ("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body>" + answer + "</s:Body></s:Envelope>").getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().add("Content-Type", "text/xml; charset=utf-8");
            x.sendResponseHeaders(200, out.length);
            x.getResponseBody().write(out);
            x.close();
        });
        fake.start();
        try {
            String settings = ok(get("/api/settings"), null);
            ok(put("/api/settings"), settings.replaceAll("\"taxNo\":\"[0-9]*\"", "\"taxNo\":\"4540536920\""));
            ok(put("/api/einvoice/config"), "{\"provider\":\"edm\",\"username\":\"servis\",\"secret\":\"yanlis\",\"url\":\"http://localhost:18734/edm\"}");
            String bad = ok(post("/api/einvoice/config/test"), null);
            assertThat(JsonPath.<Boolean>read(bad, "$.ok")).isFalse();
            assertThat(bad).contains("şifre hatalı");
            ok(put("/api/einvoice/config"), "{\"provider\":\"edm\",\"username\":\"servis\",\"secret\":\"dogru-sifre\",\"url\":\"http://localhost:18734/edm\"}");
            assertThat(JsonPath.<Boolean>read(ok(post("/api/einvoice/config/test"), null), "$.ok")).isTrue();
            assertThat(num(ok(post("/api/incoming/fetch"), null), "$.added")).isEqualTo(1);
            assertThat(num(ok(post("/api/incoming/fetch"), null), "$.known")).as("ikinci çekişte aynı fatura yeniden açılmaz").isEqualTo(1);
            assertThat(jdbc.sql("select source from incoming_invoice where uuid = :u").param("u", "uuid-edm-" + n).query(String.class).single()).isEqualTo("entegrator");
            assertThat(seen.stream().filter(x -> x.startsWith("GetInvoiceRequest")).findFirst().orElseThrow()).contains("<SESSION_ID>oturum-77</SESSION_ID>", "<DIRECTION>IN</DIRECTION>");

            // Otomasyon: "Her sabah" kuralı aynı yoldan çeker. Elle alınmış fatura yeniden gelmez; yeni gelen için "gelen fatura" kuralı bildirim yazar
            assertThat(send(post("/api/automation/rules"), "{\"name\":\"Yanlış\",\"triggerKey\":\"zaman.hersabah\",\"action\":\"NOTIFY\",\"target\":\"ADMINS\",\"message\":\"x\"}").getStatus()).isEqualTo(422);
            assertThat(send(post("/api/automation/rules"), "{\"name\":\"Yanlış\",\"triggerKey\":\"stok.azaldi\",\"action\":\"FETCH_INCOMING\",\"message\":\"x\"}").getStatus()).isEqualTo(422);
            long daily = num(ok(post("/api/automation/rules"), "{\"name\":\"Sabah çek " + n + "\",\"triggerKey\":\"zaman.hersabah\",\"action\":\"FETCH_INCOMING\",\"message\":\"Gelen faturalar alındı\",\"active\":true}"), "$.id");
            long tell = num(ok(post("/api/automation/rules"), "{\"name\":\"Gelen haber " + n + "\",\"triggerKey\":\"gelen.fatura\",\"action\":\"NOTIFY\",\"target\":\"ADMINS\",\"message\":\"{musteri}: {belge} geldi\",\"active\":true}"), "$.id");
            ok(post("/api/automation/rules/" + daily + "/run"), null);
            assertThat(JsonPath.<String>read(ok(get("/api/automation/rules/" + daily + "/log"), null), "$[0].result")).as("elle alınan yeniden gelmez").isEqualTo("Yeni gelen fatura yok");
            assertThat(JsonPath.<List<Object>>read(ok(get("/api/automation/rules/" + tell + "/log"), null), "$")).isEmpty();
            // Aynı gün ikinci kez çalışmaz (günde bir); ertesi gün yeni fatura gelince bildirim kuralı çalışır
            assertThat(num(ok(post("/api/automation/rules/" + daily + "/run"), null), "$.done")).isZero();
            jdbc.sql("delete from automation_log where rule_id = :r").param("r", daily).update();
            jdbc.sql("delete from incoming_invoice where uuid = :u").param("u", "uuid-edm-" + n).update();
            assertThat(num(ok(post("/api/automation/rules/" + daily + "/run"), null), "$.done")).isEqualTo(1);
            assertThat(JsonPath.<String>read(ok(get("/api/automation/rules/" + daily + "/log"), null), "$[0].result")).isEqualTo("1 fatura alındı");
            assertThat(JsonPath.<String>read(ok(get("/api/automation/rules/" + tell + "/log"), null), "$[0].title")).isEqualTo("EDM2026" + n + "01");
            ok(delete("/api/automation/rules/" + daily), null);
            ok(delete("/api/automation/rules/" + tell), null);
            ok(put("/api/settings"), settings);
        } finally {
            fake.stop(0);
            ok(put("/api/einvoice/config"), "{\"provider\":null}");
        }
    }

    /** Uyumsoft'tan gelen fatura: belge yanıtın içinde, servisin kendi ad alanındaki "Invoice" öğesinde UBL olarak gelir. */
    @Test
    void uyumsoftGelenFaturayiCeker() throws Exception {
        String doc = ubl("uuid-uyum-" + n, "UYM2026" + n + "01", "90002" + n + "1", "Drum " + n);
        String inner = doc.substring(doc.indexOf('>', doc.indexOf("<Invoice")) + 1, doc.lastIndexOf("</Invoice>"));
        List<String> seen = new java.util.concurrent.CopyOnWriteArrayList<>();
        var fake = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("localhost", 18735), 0);
        fake.createContext("/uyum", x -> {
            seen.add(x.getRequestHeaders().getFirst("SOAPAction") + " " + new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = ("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body><GetInboxInvoicesResponse xmlns=\"http://tempuri.org/\"><GetInboxInvoicesResult IsSucceded=\"true\">"
                    + "<Value PageIndex=\"0\" PageSize=\"50\" TotalCount=\"1\" TotalPages=\"1\"><Items><Invoice xmlns:cac=\"urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2\" "
                    + "xmlns:cbc=\"urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2\">" + inner + "</Invoice><Scenario>eInvoice</Scenario></Items></Value>"
                    + "</GetInboxInvoicesResult></GetInboxInvoicesResponse></s:Body></s:Envelope>").getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().add("Content-Type", "text/xml; charset=utf-8");
            x.sendResponseHeaders(200, out.length);
            x.getResponseBody().write(out);
            x.close();
        });
        fake.start();
        try {
            ok(put("/api/einvoice/config"), "{\"provider\":\"uyumsoft\",\"username\":\"servis\",\"secret\":\"deneme\",\"url\":\"http://localhost:18735/uyum\"}");
            assertThat(num(ok(post("/api/incoming/fetch"), null), "$.added")).isEqualTo(1);
            long id = jdbc.sql("select id from incoming_invoice where uuid = :u").param("u", "uuid-uyum-" + n).query(Long.class).single();
            String d = ok(get("/api/incoming/" + id), null);
            assertThat(JsonPath.<String>read(d, "$.invoice.no")).isEqualTo("UYM2026" + n + "01");
            assertThat(JsonPath.<String>read(d, "$.lines[0].description")).isEqualTo("Drum " + n);
            assertThat(dbl(d, "$.invoice.total")).isEqualTo(1140);
            assertThat(seen.get(0)).contains("IIntegration/GetInboxInvoices", "SetTaken=\"false\"", "<o:Username>servis</o:Username>");
        } finally {
            fake.stop(0);
            ok(put("/api/einvoice/config"), "{\"provider\":null}");
        }
    }

    @Test
    void maliMusavirPaketiVeRolu() throws Exception {
        invoice(customer("Müşavir müşterisi"), 1000);
        MockHttpServletResponse r = send(get("/api/accounting/export?format=musavir&from=" + today.substring(0, 8) + "01&to=" + today), null);
        assertThat(r.getStatus()).isEqualTo(200);
        List<String> names = new ArrayList<>();
        String sales = null;
        try (ZipInputStream zip = new ZipInputStream(new java.io.ByteArrayInputStream(r.getContentAsByteArray()), StandardCharsets.UTF_8)) {
            for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                names.add(e.getName());
                if (e.getName().startsWith("1-")) sales = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        assertThat(names).hasSize(13).contains("5-kdv-ozeti.csv", "6-kasa-ve-banka-hareketleri.csv", "10-musteri-cari-bakiyeleri.csv", "OKU.txt");
        assertThat(sales).contains("Müşavir müşterisi " + n);
        assertThat(JsonPath.<List<String>>read(ok(get("/api/roles/options"), null), "$.templates[*].name")).contains("Mali müşavir");
    }
}
