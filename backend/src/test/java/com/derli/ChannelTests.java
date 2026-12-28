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
@TestPropertySource(properties = {"derli.trendyol-url=http://localhost:18736/trendyol", "derli.n11-url=http://localhost:18739/n11", "derli.hepsiburada-url=http://localhost:18739/hb", "derli.ikas-url=http://localhost:18739/ikasapi",
        "derli.amazon-auth-url=http://localhost:18739/amzauth", "derli.amazon-url=http://localhost:18739/amz", "derli.idefix-url=http://localhost:18739/idefix"})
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

    /** N11, Hepsiburada, ikas ve Shopify: her biri kendi cevabını ortak sipariş biçimine çevirir; tutarlar satışa KDV hariç yazılır. */
    @Test
    void digerKanallarKendiDilindenOkunur() throws Exception {
        long product = product("KNL", 120);
        String sku = "KNL" + n;
        List<String> seen = new CopyOnWriteArrayList<>();
        HttpServer fake = HttpServer.create(new InetSocketAddress("localhost", 18739), 0);
        fake.createContext("/n11/rest/delivery/v1/shipmentPackages", x -> {
            seen.add("n11 " + x.getRequestURI().getQuery() + " " + x.getRequestHeaders().getFirst("appkey") + "/" + x.getRequestHeaders().getFirst("appsecret"));
            answer(x, "application/json", """
                    {"pageCount":1,"totalPages":1,"page":0,"size":100,"content":[{"id":7001%1$d,"orderNumber":"N-%1$d","customerfullName":"Nur Ak","customerEmail":"nur@ornek.test","totalAmount":220.0,"lastModifiedDate":1798500000000,
                      "billingAddress":{"address":"Sok 1","city":"Konya","district":"Selçuklu","gsm":"0500"},
                      "lines":[{"stockCode":"%2$s","barcode":"869","productName":"N11 ürünü","quantity":2,"price":120.0,"sellerInvoiceAmount":220.0,"vatRate":10}]}]}
                    """.formatted(n, sku));
        });
        fake.createContext("/hb/orders/merchantid/55", x -> {
            seen.add("hb " + x.getRequestHeaders().getFirst("Authorization") + " " + x.getRequestHeaders().getFirst("User-Agent"));
            answer(x, "application/json", """
                    {"totalCount":2,"limit":50,"offset":0,"items":[
                      {"id":"a","orderNumber":"HB-%1$d","orderDate":"%3$sT09:00:00","merchantSku":"%2$s","sku":"HBV1","name":"HB ürünü","quantity":1,"unitPrice":{"amount":120.0,"currency":"TRY"},"totalPrice":{"amount":120.0,"currency":"TRY"},"vatRate":20,"customerName":"Ece Su"},
                      {"id":"b","orderNumber":"HB-%1$d","orderDate":"%3$sT09:00:00","merchantSku":"%2$s","sku":"HBV1","name":"HB ürünü","quantity":2,"unitPrice":{"amount":120.0,"currency":"TRY"},"totalPrice":{"amount":240.0,"currency":"TRY"},"vatRate":20,"customerName":"Ece Su"}]}
                    """.formatted(n, sku, today));
        });
        fake.createContext("/ikasstore/api/admin/oauth/token", x -> {
            seen.add("ikas-token " + new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            answer(x, "application/json", "{\"access_token\":\"tkn-1\",\"token_type\":\"Bearer\",\"expires_in\":14400}");
        });
        fake.createContext("/ikasapi/api/v1/admin/graphql", x -> {
            String q = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            seen.add("ikas " + x.getRequestHeaders().getFirst("Authorization") + " " + q);
            // Sayfalamalı sorgu reddedilir (belgede biçimi açık değil); sayfalamasız sorgu cevaplanır
            answer(x, "application/json", q.contains("pagination") ? "{\"errors\":[{\"message\":\"Unknown argument\"}]}" : """
                    {"data":{"listOrder":{"data":[
                      {"id":"ik-%1$d","orderNumber":"IK-%1$d","orderedAt":%3$d,"status":"CREATED","orderPaymentStatus":"PAID","totalFinalPrice":360.0,"customer":{"fullName":"Arda Can","email":"arda%1$d@ornek.test"},
                       "billingAddress":{"addressLine1":"Cad 9","city":{"name":"Adana"}},"orderLineItems":[{"quantity":3,"price":130.0,"finalPrice":120.0,"taxValue":20,"variant":{"name":"ikas ürünü","sku":"%2$s","barcodeList":["869"]}}]},
                      {"id":"ik-x-%1$d","orderNumber":"IK-X","orderedAt":%3$d,"status":"CREATED","orderPaymentStatus":"WAITING","totalFinalPrice":1.0,"orderLineItems":[]}]}}}
                    """.formatted(n, sku, System.currentTimeMillis() - 3_600_000L));
        });
        fake.createContext("/shop/admin/api/2026-10/orders.json", x -> {
            seen.add("shopify " + x.getRequestHeaders().getFirst("X-Shopify-Access-Token") + " " + x.getRequestURI().getQuery());
            answer(x, "application/json", """
                    {"orders":[{"id":88%1$d,"name":"#10%1$d","created_at":"%3$sT08:00:00+03:00","total_price":"228.00","taxes_included":false,"email":"sh%1$d@ornek.test","billing_address":{"name":"Lale Er","city":"Muğla","address1":"Yol 2"},
                      "line_items":[{"sku":"%2$s","name":"Shopify ürünü","quantity":2,"price":"100.00","total_discount":"10.00","tax_lines":[{"rate":0.2,"price":"38.00"}]}]}]}
                    """.formatted(n, sku, today));
        });
        fake.createContext("/amzauth/auth/o2/token", x -> {
            seen.add("amz-token " + new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            answer(x, "application/json", "{\"access_token\":\"Atza-1\",\"token_type\":\"bearer\",\"expires_in\":3600}");
        });
        fake.createContext("/amz/orders/2026-01-01/orders", x -> {
            seen.add("amz " + x.getRequestHeaders().getFirst("x-amz-access-token") + " " + x.getRequestURI().getQuery());
            answer(x, "application/json", """
                    {"orders":[{"orderId":"171-%1$07d-1234567","createdTime":"%3$sT08:00:00Z","lastUpdatedTime":"%3$sT08:00:00Z","salesChannel":{"marketplaceId":"A33AVAJ2PDY3EV"},
                      "proceeds":{"grandTotal":{"amount":"216.00","currencyCode":"TRY"}},"fulfillment":{"fulfillmentStatus":"UNSHIPPED","fulfilledBy":"MERCHANT"},
                      "orderItems":[{"orderItemId":"1","quantityOrdered":2,"product":{"asin":"B0TEST","title":"Amazon ürünü","sellerSku":"%2$s","price":{"unitPrice":{"amount":"100.00","currencyCode":"TRY"}}},
                        "proceeds":{"proceedsTotal":{"amount":"216.00","currencyCode":"TRY"},"breakdowns":[{"type":"ITEM","subtotal":{"amount":"200.00","currencyCode":"TRY"}},{"type":"DISCOUNT","subtotal":{"amount":"-20.00","currencyCode":"TRY"}},{"type":"TAX","subtotal":{"amount":"36.00","currencyCode":"TRY"}}]}}]}]}
                    """.formatted(n, sku, today));
        });
        fake.createContext("/idefix/oms/77/list", x -> {
            seen.add("idefix " + x.getRequestHeaders().getFirst("X-API-KEY") + " " + x.getRequestURI().getQuery());
            answer(x, "application/json", """
                    {"totalCount":1,"itemCount":1,"pageCount":1,"currentPage":1,"limit":50,"items":[{"id":6000%1$d,"orderNumber":"IDE-%1$d","status":"created","orderDate":"%3$sT11:24:25+03:00","totalPrice":240,"discountedTotalPrice":240,
                      "customerContactName":"Cem Öz","customerContactMail":"cem@ornek.test","invoiceAddress":{"fullName":"Cem Öz","address1":"Sok 7","city":"Bursa","county":"Nilüfer","taxNumber":"","identificationNumber":"11111111110","isCommercial":false},
                      "items":[{"id":1,"productName":"idefix ürünü","barcode":"869","merchantSku":"%2$s","price":120,"discountedTotalPrice":120,"vatRate":20},
                               {"id":2,"productName":"idefix ürünü","barcode":"869","merchantSku":"%2$s","price":120,"discountedTotalPrice":120,"vatRate":20}]}]}
                    """.formatted(n, sku, today));
        });
        fake.start();
        try {
            String tail = ",\"customerMode\":\"ONE\",\"moveStock\":false}";
            ok(post("/api/channels/connections"), "{\"kind\":\"n11\",\"name\":\"N11 " + n + "\",\"apiKey\":\"app-key\",\"secret\":\"app-secret\"" + tail);
            ok(post("/api/channels/connections"), "{\"kind\":\"hepsiburada\",\"name\":\"HB " + n + "\",\"sellerId\":\"55\",\"apiKey\":\"hbkullanici\",\"secret\":\"hbsifre\"" + tail);
            ok(post("/api/channels/connections"), "{\"kind\":\"ikas\",\"name\":\"ikas " + n + "\",\"url\":\"http://localhost:18739/ikasstore\",\"apiKey\":\"cid\",\"secret\":\"csec\"" + tail);
            // Shopify'da ayrı anahtar yoktur, yalnızca erişim anahtarı
            ok(post("/api/channels/connections"), "{\"kind\":\"shopify\",\"name\":\"Shopify " + n + "\",\"url\":\"http://localhost:18739/shop\",\"secret\":\"shpat_deneme\"" + tail);

            // Amazon: üçüncü gizli değer (yenileme anahtarı) zorunlu; pazar yeri kodu satıcı numarası alanında
            String amazon = "{\"kind\":\"amazon\",\"name\":\"Amazon " + n + "\",\"sellerId\":\"A33AVAJ2PDY3EV\",\"apiKey\":\"amzn1.cid\",\"secret\":\"amz-sec\"";
            assertThat(send(post("/api/channels/connections"), amazon + tail).getStatus()).isEqualTo(422);
            assertThat(ok(post("/api/channels/connections"), amazon + ",\"token\":\"Atzr-yenile\"" + tail)).doesNotContain("Atzr-yenile");
            ok(post("/api/channels/connections"), "{\"kind\":\"idefix\",\"name\":\"idefix " + n + "\",\"sellerId\":\"77\",\"apiKey\":\"idf-key\",\"secret\":\"idf-sec\"" + tail);

            String got = ok(post("/api/channels/fetch"), null);
            assertThat(num(got, "$.added")).as(got).isEqualTo(6);
            assertThat(num(got, "$.sold")).isEqualTo(6);
            String done = ok(get("/api/channels/orders?status=DONE"), null);
            java.util.function.Function<String, String> saleOf = no -> {
                try {
                    return ok(get("/api/sales/" + ((Number) JsonPath.<List<Object>>read(done, "$[?(@.orderNo=='" + no + "')].saleId").get(0)).longValue()), null);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            };
            // N11: satır 220 (KDV dahil, %10) / 2 adet = birim 110, net 100 × 2 = 200
            String n11 = saleOf.apply("N-" + n);
            assertThat(dbl(n11, "$.sale.net")).isEqualTo(200);
            assertThat(dbl(n11, "$.sale.total")).isEqualTo(220);
            assertThat(num(n11, "$.lines[0].productId")).isEqualTo(product);
            // Hepsiburada: aynı siparişin iki kalemi tek satışta; 120 + 240 KDV dahil = net 300
            String hb = saleOf.apply("HB-" + n);
            assertThat(dbl(hb, "$.sale.net")).isEqualTo(300);
            assertThat(JsonPath.<List<Object>>read(hb, "$.lines")).hasSize(2);
            // ikas: indirimli birim fiyat 120 × 3, %20 KDV dahil = net 300; ödemesi alınmamış sipariş gelmez
            String ik = saleOf.apply("IK-" + n);
            assertThat(dbl(ik, "$.sale.net")).isEqualTo(300);
            assertThat(JsonPath.<List<Object>>read(done, "$[?(@.orderNo=='IK-X')]")).isEmpty();
            // Shopify: fiyat KDV hariç 100, satırda 10 indirim: (100 - 5) × 2 = net 190, KDV dahil 228
            String sh = saleOf.apply("#10" + n);
            assertThat(dbl(sh, "$.sale.net")).isEqualTo(190);
            assertThat(dbl(sh, "$.sale.total")).isEqualTo(228);

            // Amazon: ürün 200 - indirim 20 = net 180, vergi 36 (%20), KDV dahil 216
            String amz = saleOf.apply("171-%07d-1234567".formatted(n));
            assertThat(dbl(amz, "$.sale.net")).isEqualTo(180);
            assertThat(dbl(amz, "$.sale.total")).isEqualTo(216);
            assertThat(JsonPath.<String>read(amz, "$.sale.note")).contains("Amazon müşterisi");
            // idefix: adet alanı yok, aynı ürünün iki satırı iki adet sayılır; 120 × 2 KDV dahil = net 200
            String idf = saleOf.apply("IDE-" + n);
            assertThat(dbl(idf, "$.sale.net")).isEqualTo(200);
            assertThat(dbl(idf, "$.lines[0].qty")).isEqualTo(2);
            assertThat(seen).anyMatch(x -> x.startsWith("amz-token") && x.contains("grant_type=refresh_token") && x.contains("refresh_token=Atzr-yenile"));
            assertThat(seen).anyMatch(x -> x.startsWith("amz Atza-1") && x.contains("marketplaceIds=A33AVAJ2PDY3EV") && x.contains("fulfilledBy=MERCHANT"));
            assertThat(seen).anyMatch(x -> x.startsWith("idefix " + java.util.Base64.getEncoder().encodeToString("idf-key:idf-sec".getBytes())) && x.contains("state=created"));
            assertThat(seen).anyMatch(x -> x.startsWith("n11 ") && x.contains("status=Created") && x.endsWith("app-key/app-secret"));
            assertThat(seen).anyMatch(x -> x.startsWith("hb Basic " + java.util.Base64.getEncoder().encodeToString("hbkullanici:hbsifre".getBytes())));
            assertThat(seen).anyMatch(x -> x.startsWith("ikas-token") && x.contains("grant_type=client_credentials") && x.contains("client_id=cid"));
            assertThat(seen).anyMatch(x -> x.startsWith("ikas Bearer tkn-1"));
            assertThat(seen).anyMatch(x -> x.startsWith("shopify shpat_deneme") && x.contains("financial_status=paid"));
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
