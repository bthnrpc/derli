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
    private static final Map<String, String> TABLE = Map.of("PURCHASE", "purchase", "CUSTOMER", "customer", "PERSON", "person");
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
        };
    }
}
