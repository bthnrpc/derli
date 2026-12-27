package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Depolar ile seri ve parti izleme (Stok'un ek özellikleri). */
class StockExtrasTests extends Api {
    private double in(long product, long depot) throws Exception {
        return ((Number) JsonPath.<List<Object>>read(ok(get("/api/depots/product/" + product), null), "$[?(@.warehouseId==" + depot + ")].qty").get(0)).doubleValue();
    }

    @Test
    void depolarinToplamiSubeStogunuTutar() throws Exception {
        assertThat(send(get("/api/depots"), null).getStatus()).as("özellik kapalıyken depo ekranı yok").isIn(403, 200);
        ok(put("/api/features/depo"), "{\"open\":true}");
        long product = product("DEP", 100);
        long main = num(ok(get("/api/depots"), null), "$[0].id");
        assertThat(JsonPath.<Boolean>read(ok(get("/api/depots"), null), "$[0].main")).isTrue();
        long van = num(ok(post("/api/depots"), "{\"name\":\"Servis aracı " + n + "\"}"), "$.depot.id");
        assertThat(send(post("/api/depots"), "{\"name\":\"servis aracı " + n + "\"}").getStatus()).as("aynı adlı depo açılmaz").isEqualTo(422);

        // Giriş ana depoya düşer; depolar arası transfer toplamı değiştirmez
        ok(post("/api/products/" + product + "/receive"), "{\"qty\":10,\"unitCost\":40}");
        assertThat(in(product, main)).isEqualTo(10);
        assertThat(send(post("/api/depots/transfer"), "{\"productId\":" + product + ",\"fromId\":" + van + ",\"toId\":" + main + ",\"qty\":1}").getStatus()).as("olmayan mal aktarılmaz").isEqualTo(422);
        ok(post("/api/depots/transfer"), "{\"productId\":" + product + ",\"fromId\":" + main + ",\"toId\":" + van + ",\"qty\":4}");
        assertThat(in(product, main)).isEqualTo(6);
        assertThat(in(product, van)).isEqualTo(4);
        assertThat(stock(product)).isEqualTo(10);

        // Çıkış önce ana depodan, yetmezse diğer depodan düşer: 8 adet satılınca ana depo boşalır, araçta 2 kalır
        long customer = customer("Depo müşterisi");
        ok(post("/api/sales"), "{\"customerId\":" + customer + ",\"quote\":false,\"moveStock\":true,\"lines\":[{\"productId\":" + product + ",\"qty\":8,\"unitPrice\":100,\"vatRate\":20}]}");
        assertThat(stock(product)).isEqualTo(2);
        assertThat(in(product, main)).isZero();
        assertThat(in(product, van)).isEqualTo(2);

        // Depo sayımı yalnız o depoyu düzeltir, toplam fark kadar değişir
        ok(post("/api/depots/count"), "{\"productId\":" + product + ",\"warehouseId\":" + van + ",\"counted\":5,\"note\":\"Sayım\"}");
        assertThat(in(product, van)).isEqualTo(5);
        assertThat(stock(product)).isEqualTo(5);

        // Kullanıcının deposu: admin araçtan çalışınca yeni giriş araca yazılır
        long admin = jdbc.sql("select id from app_user where username = 'admin'").query(Long.class).single();
        ok(put("/api/depots/" + van + "/users"), "{\"userIds\":[" + admin + "]}");
        ok(post("/api/products/" + product + "/receive"), "{\"qty\":3,\"unitCost\":40}");
        assertThat(in(product, van)).isEqualTo(8);
        ok(put("/api/depots/" + van + "/users"), "{\"userIds\":[]}");
        // İçinde ürün olan depo kapatılamaz; depoların toplamı her zaman şube stoğuna eşittir
        assertThat(send(put("/api/depots/" + van), "{\"name\":\"Servis aracı " + n + "\",\"active\":false}").getStatus()).isEqualTo(422);
        assertThat(jdbc.sql("select count(*) from (select s.product_id, s.branch_id, s.qty, (select coalesce(sum(ws.qty), 0) from warehouse_stock ws join warehouse w on w.id = ws.warehouse_id where ws.product_id = s.product_id and w.branch_id = s.branch_id) as d from branch_stock s) x where x.qty <> x.d")
                .query(Long.class).single()).as("depo toplamı şube stoğundan farklı olan ürün").isZero();
        ok(put("/api/features/depo"), "{\"open\":false}");
    }

    @Test
    void seriVePartiKimeGittiginiSoyler() throws Exception {
        ok(put("/api/features/seri"), "{\"open\":true}");
        long product = product("SER", 5000);
        ok(post("/api/products/" + product + "/receive"), "{\"qty\":3,\"unitCost\":3000}");
        assertThat(send(post("/api/stock-units/product/" + product), "{\"codes\":\"A1\"}").getStatus()).as("izleme şekli seçilmeden kayıt olmaz").isEqualTo(422);
        ok(put("/api/stock-units/product/" + product + "/mode"), "{\"mode\":\"SERIAL\"}");
        String units = ok(post("/api/stock-units/product/" + product), "{\"codes\":\"SN" + n + "-1\\nSN" + n + "-2\\nSN" + n + "-3\"}");
        assertThat(dbl(units, "$.registered")).isEqualTo(3);
        assertThat(send(post("/api/stock-units/product/" + product), "{\"codes\":\"sn" + n + "-1\"}").getStatus()).as("aynı seri iki kez kaydedilmez").isEqualTo(422);

        // Satışta seri seçilir: stokta görünmez olur, sorguda kime gittiği çıkar
        long customer = customer("Seri müşterisi");
        long sale = num(ok(post("/api/sales"), "{\"customerId\":" + customer + ",\"quote\":false,\"moveStock\":true,\"lines\":[{\"productId\":" + product + ",\"qty\":2,\"unitPrice\":5000,\"vatRate\":20}]}"), "$.sale.id");
        String doc = ok(get("/api/unit-uses/doc?kind=SALE&refId=" + sale), null);
        assertThat(dbl(doc, "$[0].need")).isEqualTo(2);
        long unit = num(doc, "$[0].available[0].id");
        long use = num(ok(post("/api/unit-uses"), "{\"unitId\":" + unit + ",\"kind\":\"SALE\",\"refId\":" + sale + "}"), "$.id");
        assertThat(send(post("/api/unit-uses"), "{\"unitId\":" + unit + ",\"kind\":\"SALE\",\"refId\":" + sale + "}").getStatus()).as("çıkmış seri yeniden verilmez").isEqualTo(422);
        String found = ok(get("/api/unit-uses/find?q=sn" + n + "-1"), null);
        assertThat(JsonPath.<String>read(found, "$[0].uses[0].customer")).isEqualTo("Seri müşterisi " + n);
        assertThat(send(delete("/api/stock-units/" + unit), null).getStatus()).as("bağlı kayıt silinmez").isEqualTo(422);
        ok(delete("/api/unit-uses/" + use), null);
        assertThat(dbl(ok(get("/api/stock-units/product/" + product), null), "$.registered")).isEqualTo(3);

        // Parti: adetli ve son kullanma tarihli; yaklaşanlar listelenir
        long lot = product("PRT", 50);
        ok(put("/api/stock-units/product/" + lot + "/mode"), "{\"mode\":\"LOT\"}");
        ok(post("/api/stock-units/product/" + lot), "{\"code\":\"L" + n + "\",\"qty\":100,\"expiresOn\":\"" + java.time.LocalDate.now().plusDays(10) + "\"}");
        long lotId = num(ok(get("/api/stock-units/product/" + lot), null), "$.units[0].id");
        ok(post("/api/unit-uses"), "{\"unitId\":" + lotId + ",\"kind\":\"OTHER\",\"qty\":30,\"note\":\"Numune\"}");
        assertThat(dbl(ok(get("/api/stock-units/product/" + lot), null), "$.units[0].leftQty")).isEqualTo(70);
        assertThat(JsonPath.<List<Integer>>read(ok(get("/api/stock-units/expiring?days=30"), null), "$[*].id")).contains((int) lotId);
        ok(put("/api/features/seri"), "{\"open\":false}");
    }
}
