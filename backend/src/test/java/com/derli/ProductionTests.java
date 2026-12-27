package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;

/** Üretim: reçeteden emir; tamamlanınca malzeme stoktan çıkar, bitmiş ürün maliyetiyle girer; geri alınınca her şey eski haline döner. */
class ProductionTests extends Api {
    private double cost(long product) throws Exception {
        return dbl(ok(get("/api/products/" + product), null), "$.avgCost");
    }

    @Test
    void uretimMalzemeyiDuserUrunuMaliyetiyleAlir() throws Exception {
        assertThat(send(get("/api/production/boms"), null).getStatus()).as("yeni uygulama kapalı gelir").isEqualTo(403);
        ok(put("/api/modules/uretim"), "{\"open\":true}");
        long wood = product("TAH", 0), screw = product("VID", 0), table = product("MAS", 3000);
        ok(post("/api/products/" + wood + "/receive"), "{\"qty\":20,\"unitCost\":100}");
        ok(post("/api/products/" + screw + "/receive"), "{\"qty\":100,\"unitCost\":2}");
        assertThat(send(post("/api/production/boms"), "{\"productId\":" + table + ",\"outputQty\":1,\"lines\":[{\"productId\":" + table + ",\"qty\":1}]}").getStatus()).as("ürün kendi malzemesi olamaz").isEqualTo(422);
        // Bir masa: 4 tahta, 16 vida, 150 ₺ işçilik
        String bom = ok(post("/api/production/boms"), "{\"productId\":" + table + ",\"outputQty\":1,\"extraCost\":150,\"lines\":[{\"productId\":" + wood + ",\"qty\":4},{\"productId\":" + screw + ",\"qty\":16}]}");
        long bomId = num(bom, "$.id");
        assertThat(dbl(bom, "$.unitCost")).as("4x100 + 16x2 + 150").isEqualTo(582);

        // 6 masa için 24 tahta gerekir, stokta 20 var: eksik görünür ve tamamlanamaz, stok değişmez
        String order = ok(post("/api/production"), "{\"bomId\":" + bomId + ",\"qty\":6}");
        long id = num(order, "$.order.id");
        assertThat(JsonPath.<String>read(order, "$.order.no")).startsWith("URE-");
        assertThat(dbl(order, "$.needs[0].missing")).isEqualTo(4);
        ok(post("/api/production/" + id + "/start"), null);
        assertThat(send(post("/api/production/" + id + "/done"), "{}").getStatus()).isEqualTo(422);
        assertThat(stock(wood)).isEqualTo(20);
        assertThat(stock(screw)).as("yarıda kalan üretim hiçbir malzemeyi düşmez").isEqualTo(100);

        // 5 masa üretilir: malzeme düşer, masa 582 ₺ maliyetle stoğa girer
        String done = ok(post("/api/production/" + id + "/done"), "{\"qty\":5}");
        assertThat(JsonPath.<String>read(done, "$.order.status")).isEqualTo("DONE");
        assertThat(dbl(done, "$.order.unitCost")).isEqualTo(582);
        assertThat(stock(wood)).isZero();
        assertThat(stock(screw)).isEqualTo(20);
        assertThat(stock(table)).isEqualTo(5);
        assertThat(cost(table)).isEqualTo(582);
        assertThat(send(post("/api/production/" + id + "/cancel"), null).getStatus()).as("tamamlanan emir iptal edilmez").isEqualTo(422);
        assertThat(send(delete("/api/production/boms/" + bomId), null).getStatus()).as("üretim yapılmış reçete silinmez").isEqualTo(422);

        // Geri alınır: masa çıkar, malzemeler aynı maliyetle döner
        ok(post("/api/production/" + id + "/undo"), null);
        assertThat(stock(table)).isZero();
        assertThat(stock(wood)).isEqualTo(20);
        assertThat(cost(wood)).isEqualTo(100);
        assertThat(JsonPath.<String>read(ok(get("/api/production/" + id), null), "$.order.status")).isEqualTo("STARTED");
        ok(post("/api/production/" + id + "/cancel"), null);
        assertThat(JsonPath.<Integer>read(ok(get("/api/production/page?f=iptal&q=" + JsonPath.<String>read(order, "$.order.no")), null), "$.total")).isEqualTo(1);
    }
}
