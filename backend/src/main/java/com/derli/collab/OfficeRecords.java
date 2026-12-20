package com.derli.collab;

import com.derli.common.ApiException;
import com.derli.work.ProjectService;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Yalnızca ofis ve yöneticinin gördüğü çekirdek kayıtlar. */
@Configuration
@RequiredArgsConstructor
class OfficeRecords {
    private static final Map<String, String> TABLE = Map.of("PURCHASE", "purchase", "CUSTOMER", "customer", "PERSON", "person", "SALE", "sale_order", "INVOICE", "invoice", "CHEQUE", "cheque");
    /** Bildirimde ve geçmişte görünen ad sütunu ile kaydın sayfası. */
    private static final Map<String, String[]> SHOWN = Map.of("PURCHASE", new String[] {"no", "/alislar/"}, "CUSTOMER", new String[] {"title", "/musteriler/"}, "SALE", new String[] {"no", "/satislar/"}, "INVOICE", new String[] {"coalesce(no, 'Fatura taslağı')", "/faturalar/"}, "CHEQUE", new String[] {"serial_no", "/cekler/"});
    private final JdbcClient jdbc;
    private final ProjectService projects;

    @Bean
    RecordAccess purchaseRecord() {
        return office("PURCHASE");
    }

    @Bean
    RecordAccess customerRecord() {
        return office("CUSTOMER");
    }

    @Bean
    RecordAccess personRecord() {
        return office("PERSON");
    }

    @Bean
    RecordAccess saleRecord() {
        return office("SALE");
    }

    @Bean
    RecordAccess invoiceRecord() {
        return office("INVOICE");
    }

    @Bean
    RecordAccess chequeRecord() {
        return office("CHEQUE");
    }

    private RecordAccess office(String entity) {
        return new RecordAccess() {
            @Override
            public String entity() {
                return entity;
            }

            @Override
            public void read(Long id) {
                projects.requireManager();
                if (jdbc.sql("select count(*) from " + TABLE.get(entity) + " where id = :i").param("i", id).query(Long.class).single() == 0) throw ApiException.notFound("Kayıt");
            }

            /** Not düşülebilen kayıtlar; çalışan kartına not düşülmez. */
            @Override
            public boolean comments() {
                return SHOWN.containsKey(entity);
            }

            @Override
            public String title(Long id) {
                String[] shown = SHOWN.get(entity);
                return shown == null ? "Kayıt" : jdbc.sql("select " + shown[0] + " from " + TABLE.get(entity) + " where id = :i").param("i", id).query(String.class).optional().orElse("Kayıt");
            }

            @Override
            public String link(Long id) {
                String[] shown = SHOWN.get(entity);
                return shown == null ? "/" : shown[1] + id;
            }
        };
    }
}
