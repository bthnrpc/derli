package com.derli.integration;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/** Nilvera REST servisi. Gerçek hesapla henüz denenmedi; önce test ortamında doğrulanmalı. */
class NilveraProvider implements EInvoiceProvider {
    private final RestClient http;

    NilveraProvider(String baseUrl, String apiKey) {
        http = EInvoiceProvider.client(baseUrl).defaultHeader("Authorization", "Bearer " + apiKey).defaultHeader("Accept", "application/json")
                .defaultStatusHandler(HttpStatusCode::isError, (req, res) -> {
                    String body = new String(res.getBody().readNBytes(800), StandardCharsets.UTF_8);
                    throw new Rejected(switch (res.getStatusCode().value()) {
                        case 401, 403 -> "Entegratör anahtarı geçersiz veya yetkisiz";
                        default -> "Entegratör kabul etmedi (" + res.getStatusCode().value() + "): " + body;
                    });
                }).build();
    }

    @Override
    public String name() {
        return "Nilvera";
    }

    @Override
    public Optional<String> alias(String taxNo) {
        List<Map<String, Object>> found = call(() -> http.get().uri("/general/GlobalCompany/Check/TaxNumber/{no}?globalUserType=Invoice", taxNo).retrieve().body(new ParameterizedTypeReference<>() {}));
        return found == null || found.isEmpty() ? Optional.empty() : Optional.ofNullable((String) found.getFirst().get("Name"));
    }

    @Override
    public String send(Package p) {
        LinkedMultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
        parts.add("file", new ByteArrayResource(p.xml().getBytes(StandardCharsets.UTF_8)) {
            @Override
            public String getFilename() {
                return p.officialNo() + ".xml";
            }
        });
        boolean archive = p.profile().equals("EARSIVFATURA");
        call(() -> http.post().uri(b -> archive ? b.path("/earchive/Send/Xml").build() : b.path("/einvoice/Send/Xml").queryParam("Alias", "{a}").build(p.alias()))
                .contentType(MediaType.MULTIPART_FORM_DATA).body(parts).retrieve().toBodilessEntity());
        return p.uuid();
    }

    @Override
    public Status status(String profile, String remoteId) {
        boolean archive = profile.equals("EARSIVFATURA");
        Map<String, Object> r = call(() -> http.get().uri(archive ? "/earchive/Invoices/{id}/Status" : "/einvoice/Sale/{id}/Status", remoteId).retrieve().body(new ParameterizedTypeReference<>() {}));
        if (r == null) return new Status("SENT", null);
        Object code = archive ? r.get("StatusCode") : part(r, "InvoiceStatus", "Code");
        if ("rejected".equals(part(r, "Answer", "AnswerCode"))) return new Status("FAILED", "Alıcı reddetti: " + part(r, "Answer", "AnswerNote"));
        Object detail = archive ? r.get("StatusDetail") : part(r, "InvoiceStatus", "DetailDescription");
        if ("error".equals(code)) return new Status("FAILED", detail == null ? "Entegratör hata bildirdi" : detail.toString());
        return new Status("succeed".equals(code) ? "ACCEPTED" : "SENT", null);
    }

    /** Gelen e-Faturalar: liste sayfa sayfa okunur, her belgenin UBL'i ayrıca alınır. */
    @Override
    @SuppressWarnings("unchecked")
    public List<Incoming> inbox(java.time.LocalDate since) {
        List<Incoming> out = new java.util.ArrayList<>();
        for (int page = 1; page <= 10; page++) {
            int at = page;
            Map<String, Object> r = call(() -> http.get().uri(b -> b.path("/einvoice/Purchase").queryParam("StartDate", since.toString()).queryParam("Page", at).queryParam("PageSize", 50).build())
                    .retrieve().body(new ParameterizedTypeReference<>() {}));
            List<Map<String, Object>> rows = r == null || !(r.get("Content") instanceof List<?>) ? List.of() : (List<Map<String, Object>>) r.get("Content");
            for (Map<String, Object> row : rows) {
                String uuid = String.valueOf(row.get("UUID"));
                String xml = call(() -> http.get().uri("/einvoice/Purchase/{id}/xml", uuid).accept(MediaType.APPLICATION_XML, MediaType.TEXT_PLAIN, MediaType.APPLICATION_JSON).retrieve().body(String.class));
                if (xml != null && xml.contains("<")) out.add(new Incoming(uuid, xml.startsWith("\"") ? xml.substring(1, xml.length() - 1).replace("\\\"", "\"").replace("\\n", "\n") : xml));
            }
            if (rows.size() < 50) break;
        }
        return out;
    }

    /** e-İrsaliye: belge UBL dosyası olarak yüklenir (edespatch/Send/Xml). */
    @Override
    public String sendDespatch(Despatch p) {
        LinkedMultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
        parts.add("file", new ByteArrayResource(p.xml().getBytes(StandardCharsets.UTF_8)) {
            @Override
            public String getFilename() {
                return p.officialNo() + ".xml";
            }
        });
        boolean aliased = p.alias() != null && !p.alias().isBlank();
        call(() -> http.post().uri(b -> aliased ? b.path("/edespatch/Send/Xml").queryParam("Alias", "{a}").build(p.alias()) : b.path("/edespatch/Send/Xml").build())
                .contentType(MediaType.MULTIPART_FORM_DATA).body(parts).retrieve().toBodilessEntity());
        return p.uuid();
    }

    @Override
    public Status despatchStatus(String remoteId) {
        Map<String, Object> r = call(() -> http.get().uri("/edespatch/Sale/{id}/Status", remoteId).retrieve().body(new ParameterizedTypeReference<>() {}));
        if (r == null) return new Status("SENT", null);
        Object code = part(r, "DespatchStatus", "Code"), detail = part(r, "DespatchStatus", "DetailDescription");
        if ("error".equals(code)) return new Status("FAILED", detail == null ? "Entegratör hata bildirdi" : detail.toString());
        return new Status("succeed".equals(code) ? "ACCEPTED" : "SENT", null);
    }

    private static Object part(Map<String, Object> r, String outer, String inner) {
        return r.get(outer) instanceof Map<?, ?> m ? m.get(inner) : null;
    }

    private static <T> T call(java.util.function.Supplier<T> request) {
        try {
            return request.get();
        } catch (ResourceAccessException e) {
            throw new Unreachable();
        }
    }
}
