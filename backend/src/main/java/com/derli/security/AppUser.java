package com.derli.security;

import com.derli.common.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
public class AppUser extends BaseEntity {
    /** Yönetici her şeyi yapar; diğer herkesin yetkisi rolünden gelir (Access). */
    public enum Role { ADMIN, USER }

    private String username;
    private String passwordHash;
    private String fullName;
    @Enumerated(EnumType.STRING)
    private Role role;
    private boolean active = true;
    /** Kullanıcının rolü. Yönetici dışında rolü olmayanın hiçbir yetkisi yoktur. */
    private Long accessRoleId;
    /** Şifre sıfırlama bağlantısının gideceği adres; boşsa kullanıcı şifresini kendisi sıfırlayamaz, yönetici değiştirir. */
    private String email;
    /** API anahtarının bağlantı kullanıcısı: şifreyle giremez, kullanıcı listesinde görünmez. */
    private boolean service;
}
