package com.derli.collab;

import com.derli.common.ApiException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Ofisin gördüğü sade kayıtlar için hazır RecordAccess: yeni uygulama kaydını tek satırla tanıtır ve not, geçmiş, bildirim (istenirse dosya)
 * paneline sahip olur. Uçlarının yetkisi SecurityConfig ve Access'te denetlendiği için burada yalnızca kaydın varlığına bakılır.
 */
public final class SimpleRecords {
    private SimpleRecords() {}

    /** titleExpr: bildirimde ve geçmişte görünen ad (SQL ifadesi); link: kaydın sayfasının adresi, sonuna kimlik eklenir. */
    public static RecordAccess of(JdbcClient jdbc, String entity, String table, String titleExpr, String link) {
        return new RecordAccess() {
            @Override
            public String entity() {
                return entity;
            }

            @Override
            public void read(Long id) {
                if (jdbc.sql("select count(*) from " + table + " where id = :i").param("i", id).query(Long.class).single() == 0) throw ApiException.notFound("Kayıt");
            }

            @Override
            public boolean comments() {
                return true;
            }

            @Override
            public String title(Long id) {
                return jdbc.sql("select " + titleExpr + " from " + table + " where id = :i").param("i", id).query(String.class).optional().orElse("Kayıt");
            }

            @Override
            public String link(Long id) {
                return link + id;
            }
        };
    }
}
