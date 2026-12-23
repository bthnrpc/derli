package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Teklif, satış ve faturanın ayrı adımlar olduğu akış. */
@SpringBootTest(properties = {"derli.admin-password=test-sifre-1"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class SaleTests {
    @Autowired MockMvc mvc;

    private MockHttpServletResponse send(MockHttpServletRequestBuilder req, String json) throws Exception {
        req.with(user("admin").roles("ADMIN")).with(csrf());
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return mvc.perform(req).andReturn().getResponse();
    }

    private String ok(MockHttpServletRequestBuilder req, String json) throws Exception {
        MockHttpServletResponse r = send(req, json);
        String body = r.getContentAsString(StandardCharsets.UTF_8);
        assertThat(r.getStatus()).as(body).isEqualTo(200);
        return body;
    }

    private static long num(String json, String path) {
        return ((Number) JsonPath.read(json, path)).longValue();
    }

    private double stock(long product) throws Exception {
        return JsonPath.<Number>read(ok(get("/api/products/" + product), null), "$.stockQty").doubleValue();
    }

    @Test
    void teklifSatisaDonerFaturaAyriAdimdir() throws Exception {
        final long customer = num(ok(post("/api/customers"), "{\"title\":\"Satış Müşterisi\",\"withholdingCode\":null,\"paymentDays\":30,\"active\":true}"), "$.id");
        long type = ((Number) JsonPath.<List<Object>>read(ok(get("/api/lookup/definitions"), null), "$[?(@.kind=='PRODUCT_TYPE')].id").get(0)).longValue();
        long product = num(ok(post("/api/products"), "{\"sku\":\"STS-1\",\"name\":\"Yazıcı Z\",\"typeId\":" + type + ",\"unit\":\"Adet\",\"salePrice\":1000,\"vatRate\":20,\"maxStock\":0,\"active\":true}"), "$.id");
        ok(post("/api/products/" + product + "/receive"), "{\"qty\":5,\"unitCost\":600}");
        String lines = "\"lines\":[{\"productId\":" + product + ",\"qty\":2,\"unitPrice\":1000},{\"description\":\"Kurulum\",\"qty\":1,\"unitPrice\":500,\"vatRate\":20}]";

        // Teklif: stok ve cari değişmez
        String quote = ok(post("/api/sales"), "{\"customerId\":" + customer + ",\"quote\":true,\"moveStock\":true," + lines + "}");
        long id = num(quote, "$.sale.id");
        assertThat(JsonPath.<String>read(quote, "$.sale.status")).isEqualTo("QUOTE");
        assertThat(JsonPath.<String>read(quote, "$.sale.no")).startsWith("TKL-");
        assertThat(JsonPath.<Number>read(quote, "$.sale.total").doubleValue()).isEqualTo(3000);
        assertThat(stock(product)).isEqualTo(5);
        assertThat(send(post("/api/sales/" + id + "/invoice"), null).getStatus()).as("teklif faturalanamaz").isEqualTo(422);

        // Onay: stok düşer, fatura hâlâ yok
        String confirmed = ok(post("/api/sales/" + id + "/confirm"), "{\"moveStock\":true}");
        assertThat(JsonPath.<String>read(confirmed, "$.sale.status")).isEqualTo("CONFIRMED");
        assertThat(stock(product)).isEqualTo(3);
        assertThat(JsonPath.<Object>read(confirmed, "$.sale.invoiceId")).isNull();
        assertThat(JsonPath.<Number>read(ok(get("/api/customers/" + customer), null), "$.balance").doubleValue()).isZero();

        // Geçmiş kendiliğinden yazılır, not düşülebilir
        assertThat(JsonPath.<List<String>>read(ok(get("/api/activity/SALE/" + id), null), "$[*].message")).containsExactly("Ürünler stoktan düşüldü", "Teklif onaylandı, satışa döndü", "Teklif oluşturuldu");
        assertThat(JsonPath.<String>read(ok(get("/api/activity/SALE/" + id), null), "$[0].byUser")).isEqualTo("Yönetici");
        ok(post("/api/comments/SALE/" + id), "{\"body\":\"Müşteri teslimatı cuma istiyor\"}");
        assertThat(JsonPath.<List<String>>read(ok(get("/api/comments/SALE/" + id), null), "$[*].body")).containsExactly("Müşteri teslimatı cuma istiyor");
        // Fatura ayrı adım: stoğa bir daha dokunmaz, kesilince cariye yazar
        long invoice = num(ok(post("/api/sales/" + id + "/invoice"), null), "$.invoiceId");
        assertThat(send(post("/api/sales/" + id + "/invoice"), null).getStatus()).as("ikinci fatura olmaz").isEqualTo(422);
        ok(post("/api/invoices/" + invoice + "/issue"), null);
        assertThat(stock(product)).isEqualTo(3);
        assertThat(JsonPath.<Number>read(ok(get("/api/customers/" + customer), null), "$.balance").doubleValue()).isEqualTo(3000);
        assertThat(send(post("/api/sales/" + id + "/cancel"), null).getStatus()).as("faturası olan satış iptal edilemez").isEqualTo(422);

        // Eski kayıt: stok düşmeden, faturasız satış
        String old = ok(post("/api/sales"), "{\"customerId\":" + customer + ",\"date\":\"2025-03-10\",\"quote\":false,\"moveStock\":false," + lines + "}");
        assertThat(JsonPath.<String>read(old, "$.sale.no")).startsWith("STS-");
        assertThat(JsonPath.<String>read(old, "$.sale.orderDate")).isEqualTo("2025-03-10");
        assertThat(stock(product)).isEqualTo(3);

        // Stok düşen satış iptal edilince stok geri gelir
        long third = num(ok(post("/api/sales"), "{\"customerId\":" + customer + ",\"quote\":false,\"moveStock\":true," + lines + "}"), "$.sale.id");
        assertThat(stock(product)).isEqualTo(1);
        assertThat(JsonPath.<String>read(ok(post("/api/sales/" + third + "/cancel"), null), "$.sale.status")).isEqualTo("CANCELLED");
        assertThat(stock(product)).isEqualTo(3);
        // Fatura kesilmeyecek satış: stoktan düşse de "Tamamlandı" olur, faturalanamaz; yeniden açılınca faturalanabilir
        String done = ok(post("/api/sales"), "{\"customerId\":" + customer + ",\"quote\":false,\"moveStock\":true,\"done\":true," + lines + "}");
        long fourth = num(done, "$.sale.id");
        assertThat(JsonPath.<String>read(done, "$.sale.status")).isEqualTo("DONE");
        assertThat(stock(product)).as("faturasız olması stoğu etkilemez").isEqualTo(1);
        assertThat(send(post("/api/sales/" + fourth + "/invoice"), null).getStatus()).isEqualTo(422);
        assertThat(JsonPath.<String>read(ok(post("/api/sales/" + fourth + "/reopen"), null), "$.sale.status")).isEqualTo("CONFIRMED");
        assertThat(JsonPath.<String>read(ok(post("/api/sales/" + fourth + "/done"), null), "$.sale.status")).isEqualTo("DONE");
        assertThat(JsonPath.<List<Object>>read(ok(get("/api/sales?customerId=" + customer), null), "$[*].id")).hasSize(4);

        // Cari satış olarak tamamlanan satış müşteriye KDV'siz tutarı borç yazar: fatura 3000 + satış 2500 (faturasız işte KDV olmaz)
        java.util.function.Supplier<Double> balance = () -> { try { return JsonPath.<Number>read(ok(get("/api/customers/" + customer), null), "$.balance").doubleValue(); } catch (Exception e) { throw new RuntimeException(e); } };
        assertThat(balance.get()).isEqualTo(5500);
        long method = ((Number) JsonPath.<List<Object>>read(ok(get("/api/lookup/definitions"), null), "$[?(@.name=='Nakit')].id").get(0)).longValue();
        String pay = "{\"amount\":%s,\"methodId\":" + method + ",\"date\":\"" + java.time.LocalDate.now() + "\"%s}";
        // Satışa bağlı tahsilat o satışı kapatır; eski tarihli fatura açık kalır
        ok(post("/api/customers/" + customer + "/payments"), pay.formatted(1000, ",\"linkKind\":\"SALE\",\"linkId\":" + fourth));
        assertThat(JsonPath.<Number>read(ok(get("/api/sales/" + fourth), null), "$.openAmount").doubleValue()).isEqualTo(1500);
        assertThat(JsonPath.<Number>read(ok(get("/api/invoices/" + invoice), null), "$.openAmount").doubleValue()).isEqualTo(3000);
        // Faturaya bağlı tahsilat faturayı kapatır
        ok(post("/api/customers/" + customer + "/payments"), pay.formatted(2500, ",\"linkKind\":\"INVOICE\",\"linkId\":" + invoice));
        assertThat(JsonPath.<Number>read(ok(get("/api/invoices/" + invoice), null), "$.openAmount").doubleValue()).isEqualTo(500);
        assertThat(JsonPath.<List<String>>read(ok(get("/api/activity/INVOICE/" + invoice), null), "$[*].message")).first().asString().startsWith("Tahsilat: 2500");
        assertThat(JsonPath.<List<String>>read(ok(get("/api/activity/CUSTOMER/" + customer), null), "$[*].message")).hasSize(2);
        // Bağlanmayan tahsilat en eski belgeden düşer: önce faturanın kalan 500'ü, sonra satış
        ok(post("/api/customers/" + customer + "/payments"), pay.formatted(700, ""));
        assertThat(JsonPath.<Number>read(ok(get("/api/invoices/" + invoice), null), "$.openAmount").doubleValue()).isZero();
        assertThat(JsonPath.<Number>read(ok(get("/api/sales/" + fourth), null), "$.openAmount").doubleValue()).isEqualTo(1300);
        assertThat(balance.get()).as("dağılımın toplamı bakiyeye eşittir").isEqualTo(1300);
        // Başka müşterinin belgesine bağlanamaz
        long other = num(ok(post("/api/customers"), "{\"title\":\"Başka Müşteri\",\"withholdingCode\":null,\"paymentDays\":30,\"active\":true}"), "$.id");
        assertThat(send(post("/api/customers/" + other + "/payments"), pay.formatted(10, ",\"linkKind\":\"SALE\",\"linkId\":" + fourth)).getStatus()).isEqualTo(422);
        // Satış yeniden açılınca borcu geri alınır
        ok(post("/api/sales/" + fourth + "/reopen"), null);
        assertThat(balance.get()).isEqualTo(-1200);

        // Çek de belgeye bağlanır: satışı kapatır, karşılıksız çıkınca o satışın borcu yeniden açılır
        long fifth = num(ok(post("/api/sales"), "{\"customerId\":" + other + ",\"quote\":false,\"moveStock\":false,\"done\":true,\"lines\":[{\"description\":\"Bakım\",\"qty\":1,\"unitPrice\":1000,\"vatRate\":20}]}"), "$.sale.id");
        long sixth = num(ok(post("/api/sales"), "{\"customerId\":" + other + ",\"date\":\"2025-01-05\",\"quote\":false,\"moveStock\":false,\"done\":true,\"lines\":[{\"description\":\"Eski iş\",\"qty\":1,\"unitPrice\":500,\"vatRate\":20}]}"), "$.sale.id");
        long cheque = num(ok(post("/api/cheques"), "{\"customerId\":" + other + ",\"kind\":\"CHEQUE\",\"serialNo\":\"CK-1\",\"amount\":1000,\"receivedOn\":\"" + java.time.LocalDate.now() + "\",\"dueOn\":\"" + java.time.LocalDate.now().plusDays(30)
                + "\",\"linkKind\":\"SALE\",\"linkId\":" + fifth + "}"), "$.id");
        assertThat(JsonPath.<Number>read(ok(get("/api/sales/" + fifth), null), "$.openAmount").doubleValue()).as("çek bağlandığı satışı kapatır").isZero();
        assertThat(JsonPath.<Number>read(ok(get("/api/sales/" + sixth), null), "$.openAmount").doubleValue()).as("daha eski iş açık kalır").isEqualTo(500);
        ok(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/cheques/" + cheque + "/status"), "{\"status\":\"BOUNCED\"}");
        assertThat(JsonPath.<Number>read(ok(get("/api/sales/" + fifth), null), "$.openAmount").doubleValue()).as("karşılıksız çıkınca borç geri açılır").isEqualTo(1000);
        // Gecikmiş borç: vadesi geçen belgelerin kalanı
        assertThat(JsonPath.<Number>read(ok(get("/api/customers/" + other), null), "$.overdue").doubleValue()).isEqualTo(500);
    }
}
