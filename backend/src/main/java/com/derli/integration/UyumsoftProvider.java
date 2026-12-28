package com.derli.integration;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
 * Uyumsoft e-Fatura servisi (SOAP 1.1). Alan adları servisin herkese açık WSDL tanımından alındı;
 * gerçek hesapla henüz denenmedi, önce test ortamında doğrulanmalı.
 */
class UyumsoftProvider implements EInvoiceProvider {
    private static final String NS = "http://tempuri.org/";
    private static final String WSSE = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd";
    private static final String WSU = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-utility-1.0.xsd";
    private final RestClient http, despatch;
    private final String user, password;

    UyumsoftProvider(String url, String user, String password) {
        this.http = EInvoiceProvider.client(url).build();
        // e-İrsaliye servisi aynı sunucuda, adı farklıdır
        this.despatch = EInvoiceProvider.client(url.endsWith("/Integration") ? url.substring(0, url.length() - "Integration".length()) + "DespatchIntegration" : url).build();
        this.user = user;
        this.password = password;
    }

    @Override
    public String name() {
        return "Uyumsoft";
    }

    /** Alıcının etiketini Uyumsoft kendisi bulur; burada yalnızca mükellef olup olmadığı sorulur. */
    @Override
    public Optional<String> alias(String taxNo) {
        Element r = call("IsEInvoiceUser", "<t:vknTckn>" + esc(taxNo) + "</t:vknTckn><t:alias></t:alias>");
        return r.getAttribute("Value").equals("true") ? Optional.of("") : Optional.empty();
    }

    @Override
    public String send(Package p) {
        boolean archive = p.profile().equals("EARSIVFATURA");
        // Belgenin kökü "Invoice" servisin kendi ad alanında olmalı, içeriği UBL olarak aynen taşınır
        String body = p.xml().substring(p.xml().indexOf('>', p.xml().indexOf("<Invoice")) + 1, p.xml().lastIndexOf("</Invoice>"));
        Element r = call("SendInvoice", "<t:invoices><t:InvoiceInfo LocalDocumentId=\"" + esc(p.officialNo()) + "\"><t:Invoice>" + body + "</t:Invoice><t:TargetCustomer VknTckn=\"" + esc(p.buyerTaxNo())
                + "\" Title=\"" + esc(p.buyerTitle()) + "\"/>" + (archive ? "<t:EArchiveInvoiceInfo DeliveryType=\"Electronic\"/>" : "") + "<t:Scenario>" + (archive ? "eArchive" : "eInvoice")
                + "</t:Scenario><t:CreateDateUtc>" + Instant.now().truncatedTo(ChronoUnit.SECONDS) + "</t:CreateDateUtc></t:InvoiceInfo></t:invoices>");
        NodeList v = r.getElementsByTagNameNS(NS, "Value");
        String id = v.getLength() == 0 ? "" : ((Element) v.item(0)).getAttribute("Id");
        return id.isBlank() ? p.uuid() : id;
    }

    @Override
    public Status status(String profile, String remoteId) {
        Element r = call("QueryOutboxInvoiceStatus", "<t:invoiceIds><t:string>" + esc(remoteId) + "</t:string></t:invoiceIds>");
        NodeList v = r.getElementsByTagNameNS(NS, "Value");
        if (v.getLength() == 0) return new Status("SENT", "Entegratör bu belge için durum dönmedi");
        Element e = (Element) v.item(0);
        String message = e.getAttribute("Message").isBlank() ? null : e.getAttribute("Message");
        return switch (e.getAttribute("Status")) {
            case "Approved" -> new Status("ACCEPTED", message);
            case "Declined", "Return", "Error" -> new Status("FAILED", message == null ? "Entegratör belgeyi reddetti" : message);
            case "Canceled", "EArchivedCanceled" -> new Status("SENT", "Entegratörde iptal edilmiş. Faturayı iptal etmek için aşağıdan işaretleyin.");
            default -> new Status("SENT", message);
        };
    }

    /**
     * Gelen e-Faturalar (GetInboxInvoices): sayfa sayfa okunur, belge UBL olarak yanıtın içinde gelir. Servisin yayımladığı tanıma göre yazıldı;
     * "alındı" işareti konmaz (SetTaken kapalı), entegratördeki durum değişmez.
     */
    @Override
    public java.util.List<Incoming> inbox(java.time.LocalDate since) {
        java.util.List<Incoming> out = new java.util.ArrayList<>();
        for (int page = 0; page < 10; page++) {
            Element r = call("GetInboxInvoices", "<t:query PageIndex=\"" + page + "\" PageSize=\"50\" SetTaken=\"false\" OnlyNewestInvoices=\"false\"><t:ExecutionStartDate>" + since
                    + "T00:00:00</t:ExecutionStartDate><t:ExecutionEndDate>" + java.time.LocalDate.now().plusDays(1) + "T00:00:00</t:ExecutionEndDate></t:query>");
            NodeList items = r.getElementsByTagNameNS(NS, "Items");
            for (int i = 0; i < items.getLength(); i++) {
                NodeList inv = ((Element) items.item(i)).getElementsByTagNameNS(NS, "Invoice");
                if (inv.getLength() == 0) continue;
                Element e = (Element) inv.item(0);
                NodeList uuid = e.getElementsByTagNameNS(Ubl.CBC, "UUID");
                try {
                    java.io.StringWriter w = new java.io.StringWriter();
                    javax.xml.transform.TransformerFactory f = javax.xml.transform.TransformerFactory.newInstance();
                    f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
                    javax.xml.transform.Transformer t = f.newTransformer();
                    t.setOutputProperty(javax.xml.transform.OutputKeys.OMIT_XML_DECLARATION, "yes");
                    t.transform(new javax.xml.transform.dom.DOMSource(e), new javax.xml.transform.stream.StreamResult(w));
                    out.add(new Incoming(uuid.getLength() == 0 ? "" : uuid.item(0).getTextContent().trim(), w.toString()));
                } catch (javax.xml.transform.TransformerException ex) {
                    // okunamayan tek belge diğerlerini durdurmaz
                }
            }
            if (items.getLength() < 50) break;
        }
        return out;
    }

    /** e-İrsaliye ayrı bir servistir (DespatchIntegration); aynı kullanıcıyla girilir. Belge UBL olarak kendi ad alanında taşınır. */
    @Override
    public String sendDespatch(Despatch p) {
        String doc = p.xml().substring(p.xml().indexOf("<DespatchAdvice"));
        Element r = call(despatch, "IDespatchIntegration", "SendDespatch", "<t:despatches><t:DespatchInfo LocalDocumentId=\"" + esc(p.officialNo()) + "\">" + doc
                + "<t:TargetCustomer VknTckn=\"" + esc(p.buyerTaxNo()) + "\"" + (p.alias() == null || p.alias().isBlank() ? "" : " Alias=\"" + esc(p.alias()) + "\"") + " Title=\"" + esc(p.buyerTitle())
                + "\"/></t:DespatchInfo></t:despatches>");
        NodeList v = r.getElementsByTagNameNS(NS, "Value");
        String id = v.getLength() == 0 ? "" : ((Element) v.item(0)).getAttribute("Id");
        return id.isBlank() ? p.uuid() : id;
    }

    @Override
    public Status despatchStatus(String remoteId) {
        Element r = call(despatch, "IDespatchIntegration", "QueryOutboxDespatchStatus", "<t:despatchIds><t:string>" + esc(remoteId) + "</t:string></t:despatchIds>");
        NodeList v = r.getElementsByTagNameNS(NS, "Value");
        if (v.getLength() == 0) return new Status("SENT", "Entegratör bu belge için durum dönmedi");
        Element e = (Element) v.item(0);
        String message = e.getAttribute("Message").isBlank() ? null : e.getAttribute("Message");
        return switch (e.getAttribute("StatusEnum")) {
            case "Approved", "PartialApproved" -> new Status("ACCEPTED", message);
            case "Error", "Canceled", "Deleted" -> new Status("FAILED", message == null ? "Entegratör belgeyi kabul etmedi" : message);
            default -> new Status("SENT", message);
        };
    }

    private Element call(String operation, String body) {
        return call(http, "IIntegration", operation, body);
    }

    private Element call(RestClient http, String service, String operation, String body) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        String envelope = "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" xmlns:t=\"" + NS + "\" xmlns:cac=\"" + Ubl.CAC + "\" xmlns:cbc=\"" + Ubl.CBC + "\"><s:Header>"
                + "<o:Security s:mustUnderstand=\"1\" xmlns:o=\"" + WSSE + "\" xmlns:u=\"" + WSU + "\"><u:Timestamp><u:Created>" + now + "</u:Created><u:Expires>" + now.plusSeconds(300) + "</u:Expires></u:Timestamp>"
                + "<o:UsernameToken><o:Username>" + esc(user) + "</o:Username><o:Password Type=\"http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0#PasswordText\">" + esc(password)
                + "</o:Password></o:UsernameToken></o:Security></s:Header><s:Body><t:" + operation + ">" + body + "</t:" + operation + "></s:Body></s:Envelope>";
        Document d;
        try {
            byte[] answer = http.post().header("SOAPAction", "\"" + NS + service + "/" + operation + "\"").contentType(new MediaType("text", "xml", StandardCharsets.UTF_8)).body(envelope.getBytes(StandardCharsets.UTF_8))
                    .exchange((req, res) -> res.getBody().readAllBytes());
            d = parse(new String(answer, StandardCharsets.UTF_8));
        } catch (ResourceAccessException e) {
            throw new Unreachable();
        }
        NodeList fault = d.getElementsByTagName("faultstring");
        if (fault.getLength() > 0) throw new Rejected("Entegratör kabul etmedi: " + fault.item(0).getTextContent());
        NodeList result = d.getElementsByTagNameNS(NS, operation + "Result");
        if (result.getLength() == 0) throw new Unreachable(); // gidip gitmediği bilinmiyor
        Element r = (Element) result.item(0);
        if (!r.getAttribute("IsSucceded").equals("true")) throw new Rejected("Entegratör kabul etmedi: " + r.getAttribute("Message"));
        return r;
    }

    private static Document parse(String xml) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            return f.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
        } catch (Exception e) {
            throw new Unreachable(); // XML olmayan yanıt: sonucu bilinmiyor
        }
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
