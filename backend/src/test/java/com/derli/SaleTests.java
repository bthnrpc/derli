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
        long customer = num(ok(post("/api/customers"), "{\"title\":\"Satış Müşterisi\",\"withholdingCode\":null,\"paymentDays\":30,\"active\":true}"), "$.id");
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
    }
}
