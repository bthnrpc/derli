package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Satış kanalları (pazaryeri ve e-ticaret siparişi) ve e-İrsaliye; kanallar ve entegratör taklit sunucudur. */
@TestPropertySource(properties = {"derli.trendyol-url=http://localhost:18736/trendyol"})
class ChannelTests extends Api {
    private static void answer(com.sun.net.httpserver.HttpExchange x, String type, String body) throws java.io.IOException {
        byte[] out = body.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().add("Content-Type", type);
        x.sendResponseHeaders(200, out.length);
        x.getResponseBody().write(out);
        x.close();
    }

    @Test
    void siparislerKanaldanGelirSatisaDoner() throws Exception {
        long known = product("TRX", 240), other = product("TRY", 100);
        List<String> seen = new CopyOnWriteArrayList<>();
        HttpServer fake = HttpServer.create(new InetSocketAddress("localhost", 18736), 0);
        fake.createContext("/trendyol/order/sellers/4321/orders", x -> {
            seen.add(x.getRequestURI().getQuery() + " | " + x.getRequestHeaders().getFirst("User-Agent") + " | " + x.getRequestHeaders().getFirst("Authorization"));
            answer(x, "application/json", """
                    {"page":0,"size":200,"totalPages":1,"totalElements":2,"content":[
                      {"id":9001%1$d,"orderNumber":"TY-%1$d-1","customerFirstName":"Ayşe","customerLastName":"Yılmaz","customerEmail":"ayse@ornek.test","totalPrice":240.00,
                       "invoiceAddress":{"fullAddress":"Örnek Mah. 1","city":"İzmir","district":"Bornova","fullName":"Ayşe Yılmaz"},"packageHistory":[{"createdDate":1798500000000,"status":"Created"}],
                       "lines":[{"merchantSku":"TRX%1$d","barcode":"869000000001","productName":"Mavi kalem","quantity":2,"price":120.00}]},
                      {"id":9002%1$d,"orderNumber":"TY-%1$d-2","customerFirstName":"Can","customerLastName":"Demir","totalPrice":60.00,"invoiceAddress":{"city":"Bursa"},
                       "lines":[{"merchantSku":"BILINMEYEN-%1$d","barcode":"869000000002","productName":"Kırmızı kalem","quantity":1,"price":60.00}]}]}
                    """.formatted(n));
        });
        fake.createContext("/woo/wp-json/wc/v3/orders", x -> {
            seen.add("woo " + x.getRequestURI().getQuery());
            answer(x, "application/json", """
                    [{"id":77%1$d,"number":"W-%1$d","date_created":"%2$sT10:00:00","total":"120.00","billing":{"first_name":"Deniz","last_name":"Kaya","company":"","email":"deniz%1$d@ornek.test","phone":"0500 000 00 00","address_1":"Sok. 3","city":"Ankara"},
                      "line_items":[{"name":"Defter","sku":"try%1$d","quantity":2,"total":"100.00","total_tax":"20.00"}]}]
                    """.formatted(n, today));
        });
        fake.start();
        try {
            // Bağlantıyı yalnız yönetici açar; gizli anahtar cevapta dönmez
            String ty = "{\"kind\":\"trendyol\",\"name\":\"Trendyol " + n + "\",\"sellerId\":\"4321\",\"apiKey\":\"anahtar-123456\",\"secret\":\"cok-gizli\",\"customerMode\":\"ONE\",\"moveStock\":false}";
            assertThat(mvc.perform(post("/api/channels/connections").with(user("ofis").roles("USER")).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                    .contentType("application/json").content(ty)).andReturn().getResponse().getStatus()).isEqualTo(403);
            assertThat(send(post("/api/channels/connections"), ty.replace("\"sellerId\":\"4321\"", "\"sellerId\":\"abc\"")).getStatus()).isEqualTo(422);
            String listed = ok(post("/api/channels/connections"), ty);
            assertThat(listed).doesNotContain("cok-gizli").doesNotContain("anahtar-123456");
            ok(post("/api/channels/connections"), "{\"kind\":\"woocommerce\",\"name\":\"Site " + n + "\",\"url\":\"http://localhost:18736/woo\",\"apiKey\":\"ck_deneme\",\"secret\":\"cs_deneme\",\"customerMode\":\"EACH\",\"moveStock\":false}");

            String got = ok(post("/api/channels/fetch"), null);
            assertThat(num(got, "$.added")).isEqualTo(3);
            assertThat(num(got, "$.sold")).as("ürünü eşleşen iki sipariş kendiliğinden satışa döner").isEqualTo(2);
            assertThat(seen.get(0)).contains("status=Created", "4321 - SelfIntegration", "Basic " + java.util.Base64.getEncoder().encodeToString("anahtar-123456:cok-gizli".getBytes()));

            // Trendyol: KDV dahil 120 ₺ × 2, ürünün KDV oranıyla (%20) net 200 ₺; satış kanalın tek müşteri kartına yazılır
            String done = ok(get("/api/channels/orders?status=DONE"), null);
            long tySale = ((Number) JsonPath.<List<Object>>read(done, "$[?(@.orderNo=='TY-" + n + "-1')].saleId").get(0)).longValue();
            String sale = ok(get("/api/sales/" + tySale), null);
            assertThat(dbl(sale, "$.sale.net")).isEqualTo(200);
            assertThat(dbl(sale, "$.sale.total")).isEqualTo(240);
            assertThat(num(sale, "$.lines[0].productId")).isEqualTo(known);
            assertThat(JsonPath.<String>read(sale, "$.sale.customerTitle")).isEqualTo("Trendyol " + n + " satışları");
            assertThat(JsonPath.<String>read(sale, "$.sale.note")).contains("TY-" + n + "-1", "Ayşe Yılmaz");
            // WooCommerce: satır KDV hariç 100 + 20; stok kodu büyük küçük harf ayırmadan eşleşir; alıcının kartı açılır
            long wooSale = ((Number) JsonPath.<List<Object>>read(done, "$[?(@.orderNo=='W-" + n + "')].saleId").get(0)).longValue();
            String w = ok(get("/api/sales/" + wooSale), null);
            assertThat(dbl(w, "$.sale.net")).isEqualTo(100);
            assertThat(JsonPath.<String>read(w, "$.sale.customerTitle")).isEqualTo("Deniz Kaya");
            assertThat(num(w, "$.lines[0].productId")).isEqualTo(other);

            // Ürünü bulunamayan sipariş bekler; ürün bir kez seçilir ve hatırlanır
            String waiting = ok(get("/api/channels/orders"), null);
            long open = ((Number) JsonPath.<List<Object>>read(waiting, "$[?(@.orderNo=='TY-" + n + "-2')].id").get(0)).longValue();
            assertThat(JsonPath.<Object>read(ok(get("/api/channels/orders/" + open), null), "$.lines[0].productId")).isNull();
            assertThat(send(post("/api/channels/orders/" + open + "/sale"), "{\"lines\":[]}").getStatus()).isEqualTo(422);
            String turned = ok(post("/api/channels/orders/" + open + "/sale"), "{\"lines\":[{\"code\":\"BILINMEYEN-" + n + "\",\"productId\":" + other + "}]}");
            assertThat(JsonPath.<String>read(turned, "$.order.status")).isEqualTo("DONE");
            assertThat(jdbc.sql("select product_id from channel_item where their_code = :k").param("k", "BILINMEYEN-" + n).query(Long.class).single()).isEqualTo(other);

            // İkinci alımda aynı siparişler yeniden açılmaz
            String again = ok(post("/api/channels/fetch"), null);
            assertThat(num(again, "$.added")).isZero();
            assertThat(num(again, "$.known")).isEqualTo(3);

            // Otomasyon: "Her sabah" kuralı aynı yoldan alır
            long rule = num(ok(post("/api/automation/rules"), "{\"name\":\"Sipariş al " + n + "\",\"triggerKey\":\"zaman.hersabah\",\"action\":\"FETCH_ORDERS\",\"message\":\"Siparişler alındı\",\"active\":true}"), "$.id");
            ok(post("/api/automation/rules/" + rule + "/run"), null);
            assertThat(JsonPath.<String>read(ok(get("/api/automation/rules/" + rule + "/log"), null), "$[0].result")).isEqualTo("Yeni sipariş yok");
            ok(delete("/api/automation/rules/" + rule), null);
        } finally {
            fake.stop(0);
            jdbc.sql("delete from sales_channel").update();
        }
    }

    @Test
    void eIrsaliyeEntegratoreGider() throws Exception {
        List<String> seen = new CopyOnWriteArrayList<>();
        HttpServer fake = HttpServer.create(new InetSocketAddress("localhost", 18737), 0);
        fake.createContext("/Services/DespatchIntegration", x -> {
            String action = x.getRequestHeaders().getFirst("SOAPAction"), body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seen.add(action + " " + body);
            String op = action.contains("SendDespatch") ? "SendDespatch" : "QueryOutboxDespatchStatus";
            answer(x, "text/xml; charset=utf-8", "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body><" + op + "Response xmlns=\"http://tempuri.org/\"><" + op + "Result IsSucceded=\"true\">"
                    + (op.equals("SendDespatch") ? "<Value Id=\"irs-77\" Number=\"IRS1\"/>" : "<Value DespatchId=\"irs-77\" StatusCode=\"1\" StatusEnum=\"Approved\"/>") + "</" + op + "Result></" + op + "Response></s:Body></s:Envelope>");
        });
        fake.start();
        String settings = ok(get("/api/settings"), null);
        try {
            ok(put("/api/settings"), settings.replaceAll("\"companyName\":\"[^\"]*\"", "\"companyName\":\"Derli Deneme\"").replaceAll("\"taxNo\":\"[^\"]*\"", "\"taxNo\":\"4540536920\"")
                    .replaceAll("\"address\":\"[^\"]*\"", "\"address\":\"Cad. 1\"").replaceAll("\"district\":\"[^\"]*\"", "\"district\":\"Şişli\"").replaceAll("\"city\":\"[^\"]*\"", "\"city\":\"İstanbul\""));
            ok(put("/api/features/sevk"), "{\"open\":true}");
            ok(put("/api/einvoice/config"), "{\"provider\":\"uyumsoft\",\"username\":\"servis\",\"secret\":\"deneme\",\"url\":\"http://localhost:18737/Services/Integration\"}");
            long customer = num(ok(post("/api/customers"), "{\"title\":\"Sevk müşterisi " + n + "\",\"taxNo\":\"4540536920\",\"taxOffice\":\"Şişli\",\"address\":\"Sok. 2\",\"district\":\"Şişli\",\"city\":\"İstanbul\",\"paymentDays\":10,\"active\":true}"), "$.id");
            long product = product("IRS", 100);
            String sale = ok(post("/api/sales"), "{\"customerId\":" + customer + ",\"quote\":false,\"moveStock\":false,\"lines\":[{\"productId\":" + product + ",\"qty\":5,\"unitPrice\":100,\"vatRate\":20}]}");
            long saleId = num(sale, "$.sale.id"), line = num(sale, "$.lines[0].id");
            long delivery = num(ok(post("/api/sales/" + saleId + "/deliveries"), "{\"date\":\"" + today + "\",\"lines\":[{\"lineId\":" + line + ",\"qty\":3}]}"), "$.deliveries[0].id");
            String at = "/api/sales/deliveries/" + delivery + "/edespatch";

            // Taşıyan yazılmadan belge hazırlanmaz
            assertThat(send(get(at + "/xml"), null).getStatus()).isEqualTo(422);
            assertThat(send(put(at), "{}").getStatus()).as("taşıyan zorunlu").isEqualTo(422);
            assertThat(send(put(at), "{\"driverIdNo\":\"12345678901\",\"driverName\":\"Ali\"}").getStatus()).as("plaka ve soyad eksik").isEqualTo(422);
            String ready = ok(put(at), "{\"driverIdNo\":\"12345678901\",\"driverName\":\"Ali\",\"driverSurname\":\"Kaya\",\"plate\":\"34 abc 123\",\"time\":\"14:30\"}");
            String no = JsonPath.read(ready, "$.officialNo");
            assertThat(no).matches("IRS" + today.substring(0, 4) + "[0-9]{9}");
            assertThat(JsonPath.<String>read(ready, "$.status")).isEqualTo("READY");
            String xml = ok(get(at + "/xml"), null);
            assertThat(xml).contains("<DespatchAdvice", "<cbc:ProfileID>TEMELIRSALIYE</cbc:ProfileID>", "<cbc:ID>" + no + "</cbc:ID>", "34ABC123", "<cbc:NationalityID>12345678901</cbc:NationalityID>",
                    "<cbc:DeliveredQuantity unitCode=\"C62\">3</cbc:DeliveredQuantity>", "<cbc:IssueTime>14:30:00</cbc:IssueTime>");

            // Gönderim ve durum; gönderilmiş belge değişmez, ikinci kez gönderilmez
            assertThat(JsonPath.<String>read(ok(post(at + "/send"), null), "$.status")).isEqualTo("SENT");
            assertThat(seen.get(0)).contains("IDespatchIntegration/SendDespatch", "<DespatchAdvice", "VknTckn=\"4540536920\"", "LocalDocumentId=\"" + no + "\"", "<o:Username>servis</o:Username>");
            assertThat(send(post(at + "/send"), null).getStatus()).isEqualTo(422);
            assertThat(send(put(at), "{\"carrierTitle\":\"Kargo A.Ş.\",\"carrierTaxNo\":\"4540536920\"}").getStatus()).isEqualTo(422);
            assertThat(JsonPath.<String>read(ok(post(at + "/refresh"), null), "$.status")).isEqualTo("ACCEPTED");
            assertThat(seen.get(1)).contains("QueryOutboxDespatchStatus", "<t:string>irs-77</t:string>");
        } finally {
            fake.stop(0);
            ok(put("/api/einvoice/config"), "{\"provider\":null}");
            ok(put("/api/features/sevk"), "{\"open\":false}");
            ok(put("/api/settings"), settings);
        }
    }
}
