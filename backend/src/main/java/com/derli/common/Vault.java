package com.derli.common;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Veritabanında duran sırları (e-posta şifresi gibi) AES-GCM ile şifreler. Şifre anahtarı veritabanında değil dosya deposundadır;
 * böylece yalnızca veritabanı yedeğini ele geçiren sırrı okuyamaz. Dosya Jira bağlantısıyla ortaktır, adı o yüzden öyledir.
 */
@Component
public class Vault {
    private final Path dir;

    Vault(@Value("${derli.files-dir}") String dir) {
        this.dir = Path.of(dir);
    }

    /** Her firmanın şifre anahtarı kendi dosya klasöründedir: bir firmanın anahtarı diğerinin sırrını açmaz. */
    private Path keyFile() {
        return com.derli.tenant.Tenants.files(dir).resolve(".jira-anahtar");
    }

    private synchronized SecretKeySpec key() {
        Path keyFile = keyFile();
        try {
            if (!Files.exists(keyFile)) {
                Files.createDirectories(keyFile.getParent());
                byte[] fresh = new byte[32];
                new SecureRandom().nextBytes(fresh);
                Files.write(keyFile, fresh);
            }
            return new SecretKeySpec(Files.readAllBytes(keyFile), "AES");
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Şifre anahtarı okunamadı", e);
        }
    }

    public byte[] encrypt(String plain) {
        try {
            byte[] iv = new byte[12];
            new SecureRandom().nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            byte[] out = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[iv.length + out.length];
            System.arraycopy(iv, 0, all, 0, iv.length);
            System.arraycopy(out, 0, all, iv.length, out.length);
            return all;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public String decrypt(byte[] all) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 0, 12));
            return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw ApiException.rule("Kayıtlı şifre okunamadı, yeniden girin");
        }
    }
}
