package com.derli.integration;

import java.time.Duration;
import java.util.Optional;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** Özel entegratör bağlantısı. Yeni bir entegratör, bu arayüzü uygulayan bir sınıfla eklenir. */
public interface EInvoiceProvider {
    String name();

    /** Alıcı e-Fatura mükellefiyse gönderim adresi (etiket), değilse boş. */
    Optional<String> alias(String taxNo);

    /** Belgeyi gönderir ve entegratördeki kimliğini döner. Kabul edilmezse {@link Rejected} atar. */
    String send(Package p);

    /** Gönderilmiş belgenin son durumu. */
    Status status(String profile, String remoteId);

    /** Firmaya gelen e-Faturalar (UBL). Entegratör desteklemiyorsa {@link Rejected} atar. */
    default java.util.List<Incoming> inbox(java.time.LocalDate since) {
        throw new Rejected(name() + " bağlantısında gelen faturaları çekme henüz yok. Faturayı entegratörünüzün ekranından indirip buraya yükleyebilirsiniz.");
    }

    record Incoming(String uuid, String xml) {}

    /** e-İrsaliye gönderir, entegratördeki kimliğini döner. Entegratör desteklemiyorsa {@link Rejected} atar. */
    default String sendDespatch(Despatch p) {
        throw new Rejected(name() + " bağlantısında e-İrsaliye gönderme henüz yok. Dosyayı indirip entegratörünüzün ekranından yükleyebilirsiniz.");
    }

    default Status despatchStatus(String remoteId) {
        return new Status("SENT", null);
    }

    /** alias: alıcının e-İrsaliye posta kutusu etiketi (boşsa entegratör kendisi bulur). */
    record Despatch(String officialNo, String uuid, String xml, String buyerTaxNo, String buyerTitle, String alias) {}

    record Package(String profile, String alias, String officialNo, String uuid, String buyerTaxNo, String buyerTitle, String xml) {}
    /** state: SENT (işleniyor veya gitti), ACCEPTED, FAILED */
    record Status(String state, String message) {}

    class Rejected extends RuntimeException {
        public Rejected(String message) {
            super(message);
        }
    }

    /** Yanıt alınamadı: belge karşıya ulaşmış da olabilir, o yüzden kendiliğinden yeniden gönderilmez. */
    class Unreachable extends RuntimeException {}

    static RestClient.Builder client(String baseUrl) {
        JdkClientHttpRequestFactory f = new JdkClientHttpRequestFactory(java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
        f.setReadTimeout(Duration.ofSeconds(60));
        return RestClient.builder().baseUrl(baseUrl).requestFactory(f);
    }
}
