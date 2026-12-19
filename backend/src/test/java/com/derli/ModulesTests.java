package com.derli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/** Yalnızca proje modülü satılmış bir kurulum. */
@SpringBootTest(properties = {"derli.admin-password=test-sifre-1", "derli.modules=proje"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ModulesTests {
    @Autowired MockMvc mvc;

    @Test
    void kapaliModulSunucudaDaCalismaz() throws Exception {
        for (String closed : new String[] {"/api/tickets", "/api/products", "/api/invoices", "/api/contracts", "/api/cheques", "/api/staff/me", "/api/purchases", "/api/finance/accounts", "/api/hr/assets"}) assertThat(status(closed)).as(closed).isEqualTo(403);
        for (String open : new String[] {"/api/plans", "/api/people", "/api/customers", "/api/dashboard"}) assertThat(status(open)).as(open).isEqualTo(200);
    }

    private int status(String path) throws Exception {
        return mvc.perform(get(path).with(user("admin").roles("ADMIN"))).andReturn().getResponse().getStatus();
    }
}
