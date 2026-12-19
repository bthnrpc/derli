package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Yöneticinin tanımladığı rolün sunucuda gerçekten uygulandığı. */
@SpringBootTest(properties = {"derli.admin-password=test-sifre-1"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AccessTests {
    @Autowired MockMvc mvc;

    @Test
    void rolAlanYetkisiniSinirlar() throws Exception {
        long role = id(send("admin", "ADMIN", post("/api/roles"), "{\"name\":\"Depocu\",\"kind\":\"OFFICE\",\"permissions\":{\"stok\":\"READ\",\"musteri\":\"WRITE\",\"finans\":\"NONE\",\"ik\":\"WRITE\"}}"));
        assertThat(send("admin", "ADMIN", post("/api/users"), "{\"username\":\"depocu\",\"fullName\":\"Depo Sorumlusu\",\"roleId\":" + role + ",\"active\":true,\"password\":\"deneme-1234\"}").getStatus()).isEqualTo(200);

        assertThat(send("depocu", "OFFICE", get("/api/products"), null).getStatus()).isEqualTo(200);
        assertThat(send("depocu", "OFFICE", post("/api/products"), "{}").getStatus()).as("yalnız görür").isEqualTo(403);
        assertThat(send("depocu", "OFFICE", get("/api/finance/accounts"), null).getStatus()).as("finans kapalı").isEqualTo(403);
        assertThat(send("depocu", "OFFICE", get("/api/invoices"), null).getStatus()).as("verilmeyen alan kapalıdır").isEqualTo(403);
        assertThat(send("depocu", "OFFICE", get("/api/customers"), null).getStatus()).isEqualTo(200);
        assertThat(send("depocu", "OFFICE", delete("/api/hr/documents/999999"), null).getStatus()).as("düzenler ama silemez").isEqualTo(403);
        assertThat(send("admin", "ADMIN", delete("/api/hr/documents/999999"), null).getStatus()).as("yönetici için engel yok").isNotEqualTo(403);
        assertThat(send("depocu", "OFFICE", get("/api/roles"), null).getStatus()).as("rolleri yalnız yönetici görür").isEqualTo(403);

        String me = send("depocu", "OFFICE", get("/api/auth/me"), null).getContentAsString();
        assertThat(JsonPath.<String>read(me, "$.access.stok")).isEqualTo("READ");
        assertThat(JsonPath.<java.util.List<String>>read(me, "$.modules")).contains("stok").doesNotContain("satis", "servis");
        String dash = send("depocu", "OFFICE", get("/api/dashboard"), null).getContentAsString();
        assertThat(JsonPath.<Number>read(dash, "$.office.cash").doubleValue()).isZero();

        // Tür üst sınırdır: teknisyen türündeki role finans açılamaz
        long tech = id(send("admin", "ADMIN", post("/api/roles"), "{\"name\":\"Saha\",\"kind\":\"TECHNICIAN\",\"permissions\":{\"servis\":\"WRITE\",\"finans\":\"WRITE\"}}"));
        String roles = send("admin", "ADMIN", get("/api/roles"), null).getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(JsonPath.<java.util.List<String>>read(roles, "$[?(@.id==" + tech + ")].permissions.finans")).containsExactly("NONE");
        assertThat(JsonPath.<java.util.List<String>>read(roles, "$[?(@.id==" + tech + ")].permissions.proje")).containsExactly("NONE");

        assertThat(send("admin", "ADMIN", delete("/api/roles/" + role), null).getStatus()).as("kullanılan rol silinmez").isEqualTo(422);
        long builtIn = ((Number) JsonPath.<java.util.List<Object>>read(roles, "$[?(@.builtIn==true)].id").get(0)).longValue();
        assertThat(send("admin", "ADMIN", delete("/api/roles/" + builtIn), null).getStatus()).as("hazır rol silinmez").isEqualTo(422);
        assertThat(send("admin", "ADMIN", delete("/api/roles/" + tech), null).getStatus()).isEqualTo(200);
    }

    @Test
    @SuppressWarnings("unchecked")
    void kayitSeciliSubeyeYazilirVeSubeyeGoreSuzulur() throws Exception {
        String org = send("admin", "ADMIN", get("/api/org"), null).getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        long company = ((Number) JsonPath.read(org, "$.companies[0].id")).longValue();
        long first = ((Number) JsonPath.read(org, "$.companies[0].branches[0].id")).longValue();
        // Tek şubede başlık verilmese de her şey görünür
        assertThat(send("admin", "ADMIN", post("/api/finance/accounts"), "{\"name\":\"Merkez kasa X\",\"kind\":\"CASH\",\"active\":true,\"methodIds\":[]}").getStatus()).isEqualTo(200);
        long second = id(send("admin", "ADMIN", post("/api/org/branches"), "{\"companyId\":" + company + ",\"name\":\"Kadıköy\",\"active\":true}"));
        assertThat(send("admin", "ADMIN", post("/api/finance/accounts").header("X-Derli-Sube", second), "{\"name\":\"Kadıköy kasa X\",\"kind\":\"CASH\",\"active\":true,\"methodIds\":[]}").getStatus()).isEqualTo(200);

        assertThat(names(get("/api/finance/accounts").header("X-Derli-Sube", first))).contains("Merkez kasa X").doesNotContain("Kadıköy kasa X");
        assertThat(names(get("/api/finance/accounts").header("X-Derli-Sube", second))).contains("Kadıköy kasa X").doesNotContain("Merkez kasa X");
        assertThat(names(get("/api/finance/accounts"))).contains("Merkez kasa X", "Kadıköy kasa X");
        assertThat(names(get("/api/finance/accounts").header("X-Derli-Sube", first + "," + second))).contains("Merkez kasa X", "Kadıköy kasa X");

        // Yalnız Kadıköy'ü görebilen kullanıcı başka şubeyi seçse de göremez
        assertThat(send("admin", "ADMIN", post("/api/users"), "{\"username\":\"kadikoy\",\"fullName\":\"Kadıköy Ofis\",\"role\":\"OFFICE\",\"active\":true,\"password\":\"deneme-1234\",\"branchIds\":[" + second + "]}").getStatus()).isEqualTo(200);
        String seen = send("kadikoy", "OFFICE", get("/api/finance/accounts").header("X-Derli-Sube", first), null).getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(JsonPath.<java.util.List<String>>read(seen, "$[*].name")).contains("Kadıköy kasa X").doesNotContain("Merkez kasa X");
        assertThat(send("kadikoy", "OFFICE", post("/api/org/branches"), "{\"companyId\":" + company + ",\"name\":\"Yeni\",\"active\":true}").getStatus()).as("şubeyi yalnız yönetici ekler").isEqualTo(403);
        assertThat(send("admin", "ADMIN", put("/api/org/branches/" + second), "{\"companyId\":" + company + ",\"name\":\"Kadıköy\",\"active\":false}").getStatus()).isEqualTo(200);
        // Diğer testin açtığı şube kalmış olabilir; hepsi kapanınca son şube kapatılamaz
        String now = send("admin", "ADMIN", get("/api/org"), null).getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        for (Object o : JsonPath.<java.util.List<Object>>read(now, "$.companies[0].branches[?(@.active==true)]")) {
            var b = (java.util.Map<String, Object>) o;
            if (((Number) b.get("id")).longValue() != first) send("admin", "ADMIN", put("/api/org/branches/" + b.get("id")), "{\"companyId\":" + company + ",\"name\":\"" + b.get("name") + "\",\"active\":false}");
        }
        assertThat(send("admin", "ADMIN", put("/api/org/branches/" + first), "{\"companyId\":" + company + ",\"name\":\"Merkez\",\"active\":false}").getStatus()).as("son şube kapatılamaz").isEqualTo(422);
    }

    @Test
    void stokSubeBasinaTutulurVeTransferEdilir() throws Exception {
        String org = send("admin", "ADMIN", get("/api/org"), null).getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        long company = ((Number) JsonPath.read(org, "$.companies[0].id")).longValue();
        long first = ((Number) JsonPath.read(org, "$.companies[0].branches[0].id")).longValue();
        long depot = id(send("admin", "ADMIN", post("/api/org/branches"), "{\"companyId\":" + company + ",\"name\":\"Depo Y\",\"active\":true}"));
        String defs = send("admin", "ADMIN", get("/api/lookup/definitions"), null).getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        long type = ((Number) JsonPath.<java.util.List<Object>>read(defs, "$[?(@.kind=='PRODUCT_TYPE')].id").get(0)).longValue();
        long product = id(send("admin", "ADMIN", post("/api/products"), "{\"sku\":\"SUBE-1\",\"name\":\"Toner Y\",\"typeId\":" + type + ",\"unit\":\"Adet\",\"salePrice\":100,\"vatRate\":20,\"maxStock\":0,\"active\":true}"));
        assertThat(send("admin", "ADMIN", post("/api/products/" + product + "/receive").header("X-Derli-Sube", first), "{\"qty\":10,\"unitCost\":50}").getStatus()).isEqualTo(200);
        assertThat(send("admin", "ADMIN", post("/api/products/" + product + "/transfer"), "{\"fromBranchId\":" + first + ",\"toBranchId\":" + depot + ",\"qty\":4}").getStatus()).isEqualTo(200);
        assertThat(send("admin", "ADMIN", post("/api/products/" + product + "/transfer"), "{\"fromBranchId\":" + depot + ",\"toBranchId\":" + first + ",\"qty\":5}").getStatus()).as("olmayan stok gönderilemez").isEqualTo(422);
        String split = send("admin", "ADMIN", get("/api/products/" + product + "/branches"), null).getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(JsonPath.<java.util.List<Number>>read(split, "$[?(@.branchId==" + first + ")].qty").get(0).doubleValue()).isEqualTo(6);
        assertThat(JsonPath.<java.util.List<Number>>read(split, "$[?(@.branchId==" + depot + ")].qty").get(0).doubleValue()).isEqualTo(4);
        // Sayım yalnızca seçili şubeyi değiştirir, toplam fark kadar oynar
        String counted = send("admin", "ADMIN", post("/api/products/" + product + "/count").header("X-Derli-Sube", depot), "{\"counted\":3,\"note\":\"sayım\"}").getContentAsString();
        assertThat(JsonPath.<Number>read(counted, "$.stockQty").doubleValue()).isEqualTo(9);
        assertThat(send("admin", "ADMIN", put("/api/org/branches/" + depot), "{\"companyId\":" + company + ",\"name\":\"Depo Y\",\"active\":false}").getStatus()).isEqualTo(200);
    }

    private java.util.List<String> names(MockHttpServletRequestBuilder req) throws Exception {
        return JsonPath.read(send("admin", "ADMIN", req, null).getContentAsString(java.nio.charset.StandardCharsets.UTF_8), "$[*].name");
    }

    private MockHttpServletResponse send(String who, String role, MockHttpServletRequestBuilder req, String json) throws Exception {
        req.with(user(who).roles(role)).with(csrf());
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return mvc.perform(req).andReturn().getResponse();
    }

    private static long id(MockHttpServletResponse r) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(200);
        return ((Number) JsonPath.read(r.getContentAsString(), "$.id")).longValue();
    }
}
