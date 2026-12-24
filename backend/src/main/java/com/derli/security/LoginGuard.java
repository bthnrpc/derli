package com.derli.security;

import com.derli.common.ApiException;
import com.derli.tenant.Tenants;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Şifre denemesi sınırı: aynı firmada aynı kullanıcı adına 15 dakikada 8 hatalı denemeden sonra giriş bir süre kapanır.
 * Sayaç bellekte durur (yeniden başlatınca sıfırlanır) ve veri değil yalnızca deneme zamanlarıdır; firma adıyla anahtarlanır.
 */
@Component
public class LoginGuard {
    private static final int LIMIT = 8;
    private static final long WINDOW = 15 * 60_000L;
    private final Map<String, Deque<Long>> failures = new ConcurrentHashMap<>();

    private static String key(String username) {
        return (Tenants.current() == null ? "" : Tenants.current()) + "|" + username.trim().toLowerCase(java.util.Locale.ROOT);
    }

    /** Giriş denenmeden önce: sınır aşıldıysa şifreye hiç bakılmaz. */
    public void check(String username) {
        Deque<Long> q = failures.get(key(username));
        if (q == null) return;
        synchronized (q) {
            long now = System.currentTimeMillis();
            while (!q.isEmpty() && now - q.peekFirst() > WINDOW) q.pollFirst();
            if (q.size() >= LIMIT) throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Çok fazla hatalı deneme yapıldı. 15 dakika sonra yeniden deneyin ya da \"Şifremi unuttum\" ile şifrenizi yenileyin");
        }
    }

    public void failed(String username) {
        Deque<Long> q = failures.computeIfAbsent(key(username), k -> new ArrayDeque<>());
        synchronized (q) {
            q.addLast(System.currentTimeMillis());
            while (q.size() > LIMIT) q.pollFirst();
        }
        // Bellek sınırsız büyümesin: çok anahtar birikirse eskiler atılır
        if (failures.size() > 20_000) failures.entrySet().removeIf(e -> { synchronized (e.getValue()) { return e.getValue().isEmpty() || System.currentTimeMillis() - e.getValue().peekLast() > WINDOW; } });
    }

    public void succeeded(String username) {
        failures.remove(key(username));
    }
}
