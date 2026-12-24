package com.derli.collab;

import com.derli.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Kayıt geçmişine yazar. Bir kayıtta önemli bir şey olduğunda (onay, fatura, tahsilat, e-posta) ilgili sınıf {@link #log} çağırır.
 * Yeni kayıt türü ya da yeni işlem yazarken geçmişe düşmesi gereken adımda bu çağrı eklenir.
 * Okuma ucu {@link ActivityController}'dadır; ikisi ayrıdır, çünkü yazan servisler kayıt erişim sınıflarına bağımlı olmamalıdır.
 */
@Component
@RequiredArgsConstructor
public class Activity {
    private final JdbcClient jdbc;
    private final CurrentUser currentUser;

    public void log(String entity, Long id, String message) {
        write(entity, id, message, false);
    }

    /** Kaydın durumunu değiştiren adım: geçmişe de yazılır, kayıt sayfasındaki "Akış" sekmesinde de görünür. */
    public void flow(String entity, Long id, String message) {
        write(entity, id, message, true);
    }

    /** Oturumu olmayan birinin (herkese açık formu dolduran müşteri) yaptığı adım; yapan olarak verilen ad yazılır. */
    public void flowBy(String who, String entity, Long id, String message) {
        write(entity, id, message, true, who);
    }

    private void write(String entity, Long id, String message, boolean flow) {
        write(entity, id, message, flow, currentUser.get().getFullName());
    }

    private void write(String entity, Long id, String message, boolean flow, String by) {
        if (id == null) return;
        jdbc.sql("insert into activity (entity, entity_id, by_user, message, flow) values (:e, :i, :b, :m, :f)").param("e", entity).param("i", id).param("b", by.length() > 120 ? by.substring(0, 120) : by)
                .param("m", message.length() > 500 ? message.substring(0, 500) : message).param("f", flow).update();
    }
}
