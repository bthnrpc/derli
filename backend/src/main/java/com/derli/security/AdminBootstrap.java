package com.derli.security;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** Boş veritabanında ilk yöneticiyi oluşturur. Sabit varsayılan şifre bilerek yok. */
@Slf4j
@Component
@Order(1)
@RequiredArgsConstructor
public class AdminBootstrap implements ApplicationRunner {
    private final AppUserRepository users;
    private final PasswordEncoder encoder;
    @Value("${derli.admin-password}")
    private String configured;

    @Override
    public void run(ApplicationArguments args) {
        if (users.count() > 0) return;
        boolean generated = configured.isBlank();
        String password = generated ? UUID.randomUUID().toString().substring(0, 13) : configured;
        AppUser admin = new AppUser();
        admin.setUsername("admin");
        admin.setFullName("Yönetici");
        admin.setRole(AppUser.Role.ADMIN);
        admin.setPasswordHash(encoder.encode(password));
        users.save(admin);
        if (generated) log.warn("İlk yönetici oluşturuldu -> kullanıcı: admin, şifre: {} (girişten sonra değiştirin)", password);
    }
}
