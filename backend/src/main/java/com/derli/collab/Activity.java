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
        if (id == null) return;
        jdbc.sql("insert into activity (entity, entity_id, by_user, message) values (:e, :i, :b, :m)").param("e", entity).param("i", id).param("b", currentUser.get().getFullName())
                .param("m", message.length() > 500 ? message.substring(0, 500) : message).update();
    }
}
