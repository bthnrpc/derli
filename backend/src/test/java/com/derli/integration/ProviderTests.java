package com.derli.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Belgedeki istek ve yanıt biçimine uyulduğunu yerel bir taklit sunucuyla sınar; gerçek hesapla denemenin yerine geçmez. */
class ProviderTests {
    private HttpServer server;
    private final Queue<String> answers = new ConcurrentLinkedQueue<>();
    private final List<String> requests = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", x -> {
            requests.add(x.getRequestMethod() + " " + x.getRequestURI() + "\n" + x.getRequestHeaders().getFirst("SOAPAction") + "\n" + new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] b = answers.remove().getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().add("Content-Type", b.length > 0 && b[0] == '<' ? "text/xml; charset=utf-8" : "application/json");
            x.sendResponseHeaders(200, b.length);
            x.getResponseBody().write(b);
            x.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static String soap(String op, String result) {
        return "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body><" + op + "Response xmlns=\"http://tempuri.org/\">" + result + "</" + op + "Response></s:Body></s:Envelope>";
    }

    private static EInvoiceProvider.Package doc(String profile) {
        var p = new Ubl.Party("Örnek & Oğulları Ltd", "4540536920", "Şişli", "Cad. 1", "Şişli", "İstanbul", null, null);
        UUID id = UUID.randomUUID();
        String xml = Ubl.xml(new Ubl.Doc(profile, "DRL2026000000001", id, LocalDate.of(2026, 1, 2), null, p, p, List.of(new Ubl.Line("Toner", BigDecimal.ONE, "Adet", BigDecimal.TEN, BigDecimal.TEN, 20)), null, null));
        return new EInvoiceProvider.Package(profile, null, "DRL2026000000001", id.toString(), "4540536920", "Örnek & Oğulları Ltd", xml);
    }

    @Test
    void uyumsoftGonderirVeDurumSorar() {
        var u = new UyumsoftProvider(url(), "kullanici", "par<ola");
        answers.add(soap("IsEInvoiceUser", "<IsEInvoiceUserResult IsSucceded=\"true\" Value=\"false\"/>"));
        assertThat(u.alias("4540536920")).isEmpty();
        answers.add(soap("SendInvoice", "<SendInvoiceResult IsSucceded=\"true\"><Value Id=\"abc\" Number=\"DRL1\" InvoiceScenario=\"eArchive\"/></SendInvoiceResult>"));
        assertThat(u.send(doc("EARSIVFATURA"))).isEqualTo("abc");
        String sent = requests.getLast();
        assertThat(sent).contains("\"http://tempuri.org/IIntegration/SendInvoice\"", "<t:Scenario>eArchive</t:Scenario>", "DeliveryType=\"Electronic\"", "<o:Username>kullanici</o:Username>", "par&lt;ola",
                "Title=\"Örnek &amp; Oğulları Ltd\"", "<t:Invoice><cbc:UBLVersionID>").doesNotContain("<?xml version=\"1.0\" encoding");
        answers.add(soap("QueryOutboxInvoiceStatus", "<QueryOutboxInvoiceStatusResult IsSucceded=\"true\"><Value Status=\"Declined\" StatusCode=\"1\" InvoiceId=\"abc\" Message=\"Adres hatalı\"/></QueryOutboxInvoiceStatusResult>"));
        assertThat(u.status("EARSIVFATURA", "abc")).isEqualTo(new EInvoiceProvider.Status("FAILED", "Adres hatalı"));
    }

    @Test
    void uyumsoftReddiVeBelirsizlikAyrilir() {
        var u = new UyumsoftProvider(url(), "k", "p");
        answers.add(soap("SendInvoice", "<SendInvoiceResult IsSucceded=\"false\" Message=\"Seri tanımsız\"/>"));
        assertThatThrownBy(() -> u.send(doc("TEMELFATURA"))).isInstanceOf(EInvoiceProvider.Rejected.class).hasMessageContaining("Seri tanımsız");
        answers.add("Bad gateway");
        assertThatThrownBy(() -> u.send(doc("TEMELFATURA"))).isInstanceOf(EInvoiceProvider.Unreachable.class);
    }

    @Test
    void nilveraDurumu() {
        var n = new NilveraProvider(url(), "anahtar");
        answers.add("{\"InvoiceStatus\":{\"Code\":\"succeed\"},\"Answer\":{\"AnswerCode\":\"unknown\"}}");
        assertThat(n.status("TEMELFATURA", "u1").state()).isEqualTo("ACCEPTED");
        assertThat(requests.getLast()).startsWith("GET /einvoice/Sale/u1/Status");
        answers.add("{\"StatusCode\":\"error\",\"StatusDetail\":\"Hatalı VKN\"}");
        assertThat(n.status("EARSIVFATURA", "u1")).isEqualTo(new EInvoiceProvider.Status("FAILED", "Hatalı VKN"));
        assertThat(requests.getLast()).startsWith("GET /earchive/Invoices/u1/Status");
    }

    @Test
    void mikroFaturaKdvsiTutarVeParolaBelgedekiGibi() {
        var line = new MikroController.Line("Kalem", BigDecimal.ONE, new BigDecimal("0.34"), 20, true, "S1");
        var head = new MikroController.Head(1L, "FTR-1", LocalDate.of(2026, 1, 2), null, new BigDecimal("0.20"), null, 1L, "C1", "x", null, null, null, null, null, null, null);
        Map<String, Object> m = MikroController.invoice(head, List.of(line, line, line), "HZM");
        BigDecimal vat = ((List<?>) m.get("detay")).stream().map(r -> (BigDecimal) ((Map<?, ?>) r).get("sth_vergi")).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(vat).isEqualByComparingTo("0.20");
        assertThat(m).containsEntry("cha_tarihi", "02.01.2026").containsEntry("cha_kod", "C1");
        assertThat(MikroController.md5("2026-12-10 123asd")).as("Mikro belgesindeki örnek").isEqualTo("e1f7846aef948c758432af7c995759bf");
    }
}
