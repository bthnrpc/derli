package com.derli.integration;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * EDM Bilişim SOAP servisi (EFaturaEDM.svc, SOAP 1.1). İstek ve alan adları servisin yayımladığı tanımdan (WSDL) alındı:
 * kök öğeler http://tempuri.org/ ad alanındadır, alt öğelerin ad alanı yoktur; oturum Login ile açılır, SESSION_ID her isteğin başlığında gider.
 * Gerçek hesapla denenmedi; yanıt alanlarının bir kısmı (CheckUser, GetInvoiceStatus) tanımda tam okunamadı, önce test ortamında doğrulanmalı.
 */
class EdmProvider implements EInvoiceProvider {
    private static final String NS = "http://tempuri.org/";
    private final RestClient http;
    private final String user, password, senderAlias, ownTaxNo;

    EdmProvider(String url, String user, String password, String senderAlias, String ownTaxNo) {
        this.http = EInvoiceProvider.client(url).build();
        this.user = user;
        this.password = password;
        this.senderAlias = senderAlias == null ? "" : senderAlias;
        this.ownTaxNo = ownTaxNo == null ? "" : ownTaxNo;
    }

    @Override
    public String name() {
        return "EDM";
    }

    private String header(String session) {
        return "<REQUEST_HEADER><SESSION_ID>" + esc(session) + "</SESSION_ID><APPLICATION_NAME>Derlip</APPLICATION_NAME><COMPRESSED>N</COMPRESSED></REQUEST_HEADER>";
    }

    private String login() {
        Document d = call("LoginRequest", "<REQUEST_HEADER><SESSION_ID>0</SESSION_ID><APPLICATION_NAME>Derlip</APPLICATION_NAME></REQUEST_HEADER><USER_NAME>" + esc(user) + "</USER_NAME><PASSWORD>" + esc(password) + "</PASSWORD>");
        String session = text(d.getDocumentElement(), "SESSION_ID");
        if (session.isBlank()) throw new Rejected("Entegratör oturum açmadı; kullanıcı adını ve şifreyi kontrol edin");
        return session;
    }

    @Override
    public Optional<String> alias(String taxNo) {
        Document d = call("CheckUserRequest", header(login()) + "<USER><IDENTIFIER>" + esc(taxNo) + "</IDENTIFIER></USER>");
        NodeList users = d.getElementsByTagName("USER");
        for (int i = 0; i < users.getLength(); i++) {
            String alias = text((Element) users.item(i), "ALIAS");
            // Gönderim adresi (posta kutusu) etiketi: "pk" ile başlayan tercih edilir
            if (!alias.isBlank() && alias.toLowerCase(java.util.Locale.ROOT).contains("pk")) return Optional.of(alias);
        }
        for (int i = 0; i < users.getLength(); i++) if (!text((Element) users.item(i), "ALIAS").isBlank()) return Optional.of(text((Element) users.item(i), "ALIAS"));
        return Optional.empty();
    }

    @Override
    public String send(Package p) {
        boolean archive = p.profile().equals("EARSIVFATURA");
        String content = Base64.getEncoder().encodeToString(p.xml().getBytes(StandardCharsets.UTF_8));
        Document d = call("SendInvoiceRequest", header(login())
                + "<SENDER vkn=\"" + esc(ownTaxNo) + "\" alias=\"" + esc(senderAlias) + "\"/>"
                + "<RECEIVER vkn=\"" + esc(p.buyerTaxNo()) + "\" alias=\"" + esc(archive || p.alias() == null ? "" : p.alias()) + "\"/>"
                + "<INVOICE TRXID=\"0\" UUID=\"" + esc(p.uuid()) + "\" ID=\"" + esc(p.officialNo()) + "\"><CONTENT>" + content + "</CONTENT></INVOICE>");
        NodeList sent = d.getElementsByTagName("INVOICE");
        return sent.getLength() > 0 && !((Element) sent.item(0)).getAttribute("UUID").isBlank() ? ((Element) sent.item(0)).getAttribute("UUID") : p.uuid();
    }

    @Override
    public Status status(String profile, String remoteId) {
        Document d = call("GetInvoiceStatusRequest", header(login()) + "<INVOICE TRXID=\"0\" UUID=\"" + esc(remoteId) + "\"/>");
        Element root = d.getDocumentElement();
        String status = text(root, "STATUS"), description = text(root, "STATUS_DESCRIPTION"), gib = text(root, "GIB_STATUS_CODE"), answer = text(root, "RESPONSE_CODE");
        String message = description.isBlank() ? null : description;
        if (answer.equalsIgnoreCase("REJECT") || answer.equalsIgnoreCase("RED")) return new Status("FAILED", "Alıcı reddetti" + (message == null ? "" : ": " + message));
        if (status.toUpperCase(java.util.Locale.ROOT).contains("FAIL") || status.toUpperCase(java.util.Locale.ROOT).contains("ERROR")) return new Status("FAILED", message == null ? "Entegratör hata bildirdi" : message);
        if (gib.equals("1300") || status.toUpperCase(java.util.Locale.ROOT).contains("SUCCEED")) return new Status("ACCEPTED", message);
        return new Status("SENT", message);
    }

    /** Gelen e-Faturalar: yön "IN", içerik base64 olarak gelir. */
    @Override
    public List<Incoming> inbox(LocalDate since) {
        Document d = call("GetInvoiceRequest", header(login()) + "<INVOICE_SEARCH_KEY><LIMIT>100</LIMIT><START_DATE>" + since + "</START_DATE><END_DATE>" + LocalDate.now().plusDays(1)
                + "</END_DATE><READ_INCLUDED>true</READ_INCLUDED><DIRECTION>IN</DIRECTION></INVOICE_SEARCH_KEY><HEADER_ONLY>N</HEADER_ONLY>");
        List<Incoming> out = new ArrayList<>();
        NodeList invoices = d.getElementsByTagName("INVOICE");
        for (int i = 0; i < invoices.getLength(); i++) {
            Element e = (Element) invoices.item(i);
            String content = text(e, "CONTENT");
            if (content.isBlank()) continue;
            try {
                out.add(new Incoming(e.getAttribute("UUID"), new String(Base64.getMimeDecoder().decode(content), StandardCharsets.UTF_8)));
            } catch (IllegalArgumentException ignored) { }
        }
        return out;
    }

    private static String text(Element in, String tag) {
        NodeList n = in.getElementsByTagName(tag);
        return n.getLength() == 0 ? "" : n.item(0).getTextContent().trim();
    }

    private Document call(String request, String body) {
        String envelope = "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body><" + request + " xmlns=\"" + NS + "\">" + body.replace("<REQUEST_HEADER>", "<REQUEST_HEADER xmlns=\"\">")
                .replaceAll("<(USER_NAME|PASSWORD|USER|SENDER|RECEIVER|INVOICE|INVOICE_SEARCH_KEY|HEADER_ONLY)([ >/])", "<$1 xmlns=\"\"$2") + "</" + request + "></s:Body></s:Envelope>";
        Document d;
        try {
            byte[] answer = http.post().header("SOAPAction", "\"" + request + "\"").contentType(new MediaType("text", "xml", StandardCharsets.UTF_8)).body(envelope.getBytes(StandardCharsets.UTF_8))
                    .exchange((req, res) -> res.getBody().readAllBytes());
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            d = f.newDocumentBuilder().parse(new InputSource(new StringReader(new String(answer, StandardCharsets.UTF_8))));
        } catch (ResourceAccessException e) {
            throw new Unreachable();
        } catch (Exception e) {
            throw new Unreachable();
        }
        NodeList fault = d.getElementsByTagName("faultstring");
        if (fault.getLength() > 0) throw new Rejected("Entegratör kabul etmedi: " + fault.item(0).getTextContent());
        NodeList error = d.getElementsByTagName("ERROR_SHORT_DES");
        if (error.getLength() > 0 && !error.item(0).getTextContent().isBlank()) throw new Rejected("Entegratör kabul etmedi: " + error.item(0).getTextContent());
        return d;
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
