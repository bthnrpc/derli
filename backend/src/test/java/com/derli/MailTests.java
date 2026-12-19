package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Belgenin PDF'e çevrilmesi ve e-posta ayarı. Gerçek bir e-posta sunucusuna gönderim burada denenmez. */
@SpringBootTest(properties = {"derli.admin-password=test-sifre-1"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class MailTests {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;

    private MockHttpServletResponse send(MockHttpServletRequestBuilder req, String json) throws Exception {
        req.with(user("admin").roles("ADMIN")).with(csrf());
        if (json != null) req.contentType(MediaType.APPLICATION_JSON).content(json);
        return mvc.perform(req).andReturn().getResponse();
    }

    @Test
    void belgePdfOlurSifreGeriDonmez() throws Exception {
        long customer = ((Number) JsonPath.read(send(post("/api/customers"), "{\"title\":\"Şığöç İşleri Ltd\",\"withholdingCode\":null,\"paymentDays\":30,\"active\":true}").getContentAsString(), "$.id")).longValue();
        String sale = send(post("/api/sales"), "{\"customerId\":" + customer + ",\"quote\":true,\"moveStock\":false,\"note\":\"Türkçe: ğüşıöç İĞÜŞÖÇ\",\"lines\":[{\"description\":\"Bakım hizmeti\",\"qty\":2,\"unitPrice\":1250.5,\"vatRate\":20}]}").getContentAsString(StandardCharsets.UTF_8);
        long id = ((Number) JsonPath.read(sale, "$.sale.id")).longValue();

        for (String theme : new String[] {"sade", "kutulu", "kalin", "cizgili", "serit"}) {
            MockHttpServletResponse pdf = send(get("/api/mail/pdf/SALE/" + id + "?theme=" + theme), null);
            assertThat(pdf.getStatus()).as(theme).isEqualTo(200);
            assertThat(pdf.getContentType()).isEqualTo("application/pdf");
            byte[] bytes = pdf.getContentAsByteArray();
            assertThat(new String(bytes, 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
            assertThat(bytes.length).as("yazı tipi gömülü olmalı").isGreaterThan(8000);
        }

        // Ayar yokken gönderim anlaşılır bir hatayla durur
        MockHttpServletResponse none = send(post("/api/mail/send"), "{\"kind\":\"SALE\",\"id\":" + id + ",\"to\":\"musteri@ornek.test\"}");
        assertThat(none.getStatus()).isEqualTo(422);
        assertThat(none.getContentAsString(StandardCharsets.UTF_8)).contains("E-posta ayarı yapılmamış");

        assertThat(send(put("/api/mail/settings"), "{\"host\":\"127.0.0.1\",\"port\":1,\"security\":\"NONE\",\"username\":\"kullanici\",\"password\":\"cok-gizli\",\"fromAddress\":\"firma@ornek.test\",\"fromName\":\"Firma\"}").getStatus()).isEqualTo(200);
        String settings = send(get("/api/mail/settings"), null).getContentAsString(StandardCharsets.UTF_8);
        assertThat(settings).contains("\"ready\":true", "\"hasPassword\":true").doesNotContain("cok-gizli");
        assertThat(jdbc.sql("select encode(password_enc, 'escape') from mail_settings").query(String.class).single()).doesNotContain("cok-gizli");
        // Şifre boş gönderilince kayıtlı şifre kalır
        assertThat(send(put("/api/mail/settings"), "{\"host\":\"127.0.0.1\",\"port\":1,\"security\":\"NONE\",\"username\":\"kullanici\",\"password\":\"\",\"fromAddress\":\"firma@ornek.test\"}").getStatus()).isEqualTo(200);
        assertThat(send(get("/api/mail/settings"), null).getContentAsString()).contains("\"hasPassword\":true");

        // Ulaşılamayan sunucu: hata döner, gönderildi diye kayıt düşmez
        assertThat(send(post("/api/mail/send"), "{\"kind\":\"SALE\",\"id\":" + id + ",\"to\":\"musteri@ornek.test\"}").getStatus()).isEqualTo(422);
        assertThat(jdbc.sql("select count(*) from mail_log").query(Long.class).single()).isZero();
    }
}
