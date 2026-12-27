package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Uçtan uca testlerin ortak yardımcıları: yönetici olarak istek atar, müşteri ve ürün açar. Yeni test sınıfı bundan türer. */
@SpringBootTest(properties = {"derli.admin-password=test-sifre-1"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
abstract class Api {
    private static final AtomicInteger SEQ = new AtomicInteger(7000);
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    int n;
    final String today = LocalDate.now().toString();

    @BeforeEach
    void next() {
        n = SEQ.incrementAndGet();
    }

    long customer(String title) throws Exception {
        return num(ok(post("/api/customers"), "{\"title\":\"" + title + " " + n + "\",\"withholdingCode\":null,\"paymentDays\":30,\"active\":true}"), "$.id");
    }

    long product(String tag, int price) throws Exception {
        return num(ok(post("/api/products"), "{\"sku\":\"" + tag + n + "\",\"name\":\"Ürün " + tag + n + "\",\"typeId\":" + definition("Yedek parça") + ",\"unit\":\"Adet\",\"salePrice\":" + price + ",\"vatRate\":20,\"maxStock\":0,\"active\":true}"), "$.id");
    }

    long supplier(String title) throws Exception {
        return num(ok(post("/api/suppliers"), "{\"title\":\"" + title + " " + n + "\",\"paymentDays\":30,\"active\":true}"), "$.id");
    }

    /** Kesilmiş fatura: satış açılır, faturası üretilir ve kesinleştirilir. */
    long invoice(long customer, int net) throws Exception {
        long sale = num(ok(post("/api/sales"), "{\"customerId\":" + customer + ",\"quote\":false,\"moveStock\":false,\"lines\":[{\"description\":\"Hizmet\",\"qty\":1,\"unitPrice\":" + net + ",\"vatRate\":20}]}"), "$.sale.id");
        long invoice = num(ok(post("/api/sales/" + sale + "/invoice"), null), "$.invoiceId");
        ok(post("/api/invoices/" + invoice + "/issue"), null);
        return invoice;
    }

    double balance(long customer) throws Exception {
        return JsonPath.<Number>read(ok(get("/api/customers/" + customer), null), "$.balance").doubleValue();
    }

    double stock(long product) throws Exception {
        return JsonPath.<Number>read(ok(get("/api/products/" + product), null), "$.stockQty").doubleValue();
    }

    long definition(String name) throws Exception {
        return ((Number) JsonPath.<List<Object>>read(ok(get("/api/lookup/definitions"), null), "$[?(@.name=='" + name + "')].id").get(0)).longValue();
    }

    static long num(String json, String path) {
        return ((Number) JsonPath.read(json, path)).longValue();
    }

    static double dbl(String json, String path) {
        return ((Number) JsonPath.read(json, path)).doubleValue();
    }

    MockHttpServletResponse send(MockHttpServletRequestBuilder req, String json) throws Exception {
        req.with(user("admin").roles("ADMIN")).with(csrf());
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return mvc.perform(req).andReturn().getResponse();
    }

    /** Oturum açmamış ziyaretçi (herkese açık sayfalar). */
    MockHttpServletResponse anon(MockHttpServletRequestBuilder req, String json) throws Exception {
        req.with(csrf());
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return mvc.perform(req).andReturn().getResponse();
    }

    String ok(MockHttpServletRequestBuilder req, String json) throws Exception {
        MockHttpServletResponse r = send(req, json);
        String body = r.getContentAsString(StandardCharsets.UTF_8);
        assertThat(r.getStatus()).as(body).isEqualTo(200);
        return body;
    }
}
