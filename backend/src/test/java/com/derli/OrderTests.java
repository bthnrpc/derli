package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Satınalma siparişi: gelen mal alış faturasıyla girilir, sipariş karşılanan miktarı izler; sipariş önerisi ve otomasyonla taslak. */
class OrderTests extends Api {
    @Test
    void siparisMalGeldikceKapanir() throws Exception {
        long supplier = supplier("Toptancı");
        long product = product("SIP", 100);
        String order = ok(post("/api/purchase-orders"), "{\"supplierId\":" + supplier + ",\"lines\":[{\"productId\":" + product + ",\"qty\":10,\"unitPrice\":50,\"vatRate\":20},{\"description\":\"Nakliye\",\"qty\":1,\"unitPrice\":200,\"vatRate\":20}]}");
        long id = num(order, "$.order.id");
        assertThat(JsonPath.<String>read(order, "$.order.no")).startsWith("SIP-");
        assertThat(dbl(order, "$.order.net")).isEqualTo(700);
        assertThat(dbl(order, "$.total")).isEqualTo(840);

        // Taslak siparişe mal girilmez; verilince ürün "yolda" görünür
        String buy = "{\"supplierId\":" + supplier + ",\"no\":\"A-%s-" + n + "\",\"docDate\":\"" + today + "\",\"orderId\":" + id + ",\"lines\":[{\"productId\":" + product + ",\"qty\":%s,\"unitPrice\":50,\"vatRate\":20,\"useKind\":\"STOCK\"}]}";
        assertThat(send(post("/api/purchases"), buy.formatted("x", "4")).getStatus()).isEqualTo(422);
        assertThat(stock(product)).as("reddedilen alış stoğa girmez").isZero();
        ok(post("/api/purchase-orders/" + id + "/send"), null);
        assertThat(dbl(ok(get("/api/purchase-orders/product/" + product), null), "$.coming")).isEqualTo(10);
        assertThat(send(put("/api/purchase-orders/" + id), "{\"supplierId\":" + supplier + ",\"lines\":[{\"productId\":" + product + ",\"qty\":1,\"unitPrice\":1,\"vatRate\":20}]}").getStatus()).as("verilmiş sipariş değişmez").isEqualTo(422);

        // Kısmi teslim: stoğu ve borcu alış yazar, sipariş kısmen geldi olur
        long first = num(ok(post("/api/purchases"), buy.formatted("1", "4")), "$.purchase.id");
        assertThat(stock(product)).isEqualTo(4);
        String partial = ok(get("/api/purchase-orders/" + id), null);
        assertThat(JsonPath.<String>read(partial, "$.order.status")).isEqualTo("PARTIAL");
        assertThat(dbl(partial, "$.lines[0].receivedQty")).isEqualTo(4);
        assertThat(JsonPath.<Integer>read(ok(get("/api/purchases/" + first), null), "$.orderId")).isEqualTo((int) id);
        assertThat(send(post("/api/purchase-orders/" + id + "/cancel"), null).getStatus()).as("mal gelmiş sipariş iptal edilmez").isEqualTo(422);

        // Alış iptal edilirse miktar siparişe geri döner
        ok(post("/api/purchases/" + first + "/cancel"), null);
        assertThat(stock(product)).isZero();
        assertThat(JsonPath.<String>read(ok(get("/api/purchase-orders/" + id), null), "$.order.status")).isEqualTo("SENT");

        // Fazlasıyla gelen: siparişe istenen kadarı sayılır; nakliye satırı da gelince sipariş tamamlanır
        ok(post("/api/purchases"), "{\"supplierId\":" + supplier + ",\"no\":\"A-2-" + n + "\",\"docDate\":\"" + today + "\",\"orderId\":" + id + ",\"lines\":[{\"productId\":" + product + ",\"qty\":12,\"unitPrice\":50,\"vatRate\":20,\"useKind\":\"STOCK\"},"
                + "{\"description\":\"Nakliye\",\"qty\":1,\"unitPrice\":200,\"vatRate\":20,\"useKind\":\"CONSUME\"}]}");
        String done = ok(get("/api/purchase-orders/" + id), null);
        assertThat(JsonPath.<String>read(done, "$.order.status")).isEqualTo("RECEIVED");
        assertThat(dbl(done, "$.lines[0].receivedQty")).isEqualTo(10);
        assertThat(stock(product)).isEqualTo(12);
        assertThat(JsonPath.<List<Integer>>read(ok(get("/api/purchase-orders/page?f=gelen&q=Toptancı " + n), null), "$.rows[*].id")).containsExactly((int) id);
    }

    @Test
    void azalanUrunIcinSiparisOnerilirVeOtomasyonTaslakAcar() throws Exception {
        long supplier = supplier("Tonerci");
        long product = num(ok(post("/api/products"), "{\"sku\":\"ONR" + n + "\",\"name\":\"Öneri ürünü " + n + "\",\"typeId\":" + definition("Yedek parça") + ",\"unit\":\"Adet\",\"salePrice\":100,\"vatRate\":20,\"minStock\":5,\"maxStock\":20,\"active\":true}"), "$.id");
        // İlk alış: son alınan tedarikçi ve fiyat öğrenilir
        ok(post("/api/purchases"), "{\"supplierId\":" + supplier + ",\"no\":\"B-" + n + "\",\"docDate\":\"" + today + "\",\"lines\":[{\"productId\":" + product + ",\"qty\":3,\"unitPrice\":40,\"vatRate\":20,\"useKind\":\"STOCK\"}]}");
        String s = "$[?(@.productId==" + product + ")]";
        String all = ok(get("/api/purchase-orders/suggestions"), null);
        assertThat(((Number) JsonPath.<List<Object>>read(all, s + ".suggested").get(0)).doubleValue()).as("hedef 20, stokta 3").isEqualTo(17);
        assertThat(((Number) JsonPath.<List<Object>>read(all, s + ".supplierId").get(0)).longValue()).isEqualTo(supplier);

        // Öneriden taslak; taslaktaki miktar öneriden düşer
        String made = ok(post("/api/purchase-orders/suggestions"), "{\"lines\":[{\"productId\":" + product + ",\"qty\":10}]}");
        long order = num(made, "$[0].id");
        assertThat(dbl(ok(get("/api/purchase-orders/" + order), null), "$.lines[0].unitPrice")).as("son alış fiyatı").isEqualTo(40);
        assertThat(((Number) JsonPath.<List<Object>>read(ok(get("/api/purchase-orders/suggestions"), null), s + ".suggested").get(0)).doubleValue()).isEqualTo(7);

        // Otomasyon: stok azalınca kalan miktar kendiliğinden açılan taslağa eklenir; ikinci çalışmada yeniden eklenmez
        long rule = num(ok(post("/api/automation/rules"), "{\"name\":\"Taslak " + n + "\",\"triggerKey\":\"stok.azaldi\",\"action\":\"ORDER\",\"message\":\"{belge}\",\"repeatDays\":1}"), "$.id");
        ok(post("/api/automation/rules/" + rule + "/run"), null);
        Long auto = jdbc.sql("select o.id from purchase_order o join purchase_order_line l on l.order_id = o.id where o.auto and o.status = 'DRAFT' and l.product_id = :p and l.qty = 7").param("p", product).query(Long.class).single();
        assertThat(auto).isNotNull();
        jdbc.sql("update automation_log set created_at = now() - interval '3 days' where rule_id = :r").param("r", rule).update();
        ok(post("/api/automation/rules/" + rule + "/run"), null);
        assertThat(jdbc.sql("select count(*) from purchase_order_line where product_id = :p").param("p", product).query(Long.class).single()).as("yeterince sipariş varken yeniden eklenmez").isEqualTo(2);
        ok(delete("/api/automation/rules/" + rule), null);
        // Her zamanki tedarikçi değiştirilebilir
        long other = supplier("Yedek tedarikçi");
        assertThat(num(ok(put("/api/purchase-orders/product/" + product), "{\"supplierId\":" + other + "}"), "$.supplierId")).isEqualTo(other);
    }
}
