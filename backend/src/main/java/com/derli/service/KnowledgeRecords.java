package com.derli.service;

import com.derli.collab.RecordAccess;
import com.derli.common.ApiException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Bilgi defteri yazısını özel alan altyapısına tanıtır: yazının alanları türüne göre Ayarlar'dan tanımlanır. */
@Configuration
class KnowledgeRecords {
    @Bean
    RecordAccess articleRecord(JdbcClient jdbc) {
        return new RecordAccess() {
            @Override
            public String entity() {
                return "ARTICLE";
            }

            @Override
            public void read(Long id) {
                if (jdbc.sql("select count(*) from kb_article where id = :i").param("i", id).query(Long.class).single() == 0) throw ApiException.notFound("Yazı");
            }

            /** Yazının türü; alanlar buna göre görünür. */
            @Override
            public Long typeId(Long id) {
                return jdbc.sql("select topic_id from kb_article where id = :i").param("i", id).query(Long.class).optional().orElse(null);
            }
        };
    }
}
