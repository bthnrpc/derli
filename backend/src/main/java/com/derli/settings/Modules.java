package com.derli.settings;

import com.derli.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Anlaşmaya göre açılan modüller. Kurulumda DERLI_MODULES ile belirlenir; kapalı modülün sunucu uçları da çalışmaz.
 * Kapatmak veri silmez. Müşteri kartı her pakette vardır.
 */
@Component
public class Modules implements HandlerInterceptor {
    public static final String SERVIS = "servis", STOK = "stok", SATIS = "satis", PROJE = "proje";
    private static final Map<String, List<String>> NEEDS = Map.ofEntries(
            Map.entry("/api/tickets", List.of(SERVIS)), Map.entry("/api/devices", List.of(SERVIS)),
            Map.entry("/api/contracts", List.of(SERVIS, SATIS)), Map.entry("/api/products", List.of(STOK)),
            Map.entry("/api/invoices", List.of(SATIS)), Map.entry("/api/cheques", List.of(SATIS)), Map.entry("/api/plans", List.of(PROJE)),
            Map.entry("/api/details", List.of(PROJE)), Map.entry("/api/people", List.of(PROJE)), Map.entry("/api/teams", List.of(PROJE)));

    private final Set<String> open;

    Modules(@Value("${derli.modules}") List<String> configured) {
        open = new LinkedHashSet<>(configured.stream().map(String::trim).filter(s -> !s.isEmpty()).toList());
        if (!Set.of(SERVIS, STOK, SATIS, PROJE).containsAll(open)) throw new IllegalStateException("Bilinmeyen modül: " + open);
        if (open.contains(SATIS) && !open.contains(STOK)) throw new IllegalStateException("Satış modülü için stok modülü de açık olmalı");
    }

    public Set<String> open() {
        return open;
    }

    public boolean has(String module) {
        return open.contains(module);
    }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
        String path = req.getRequestURI();
        for (var e : NEEDS.entrySet())
            if ((path.equals(e.getKey()) || path.startsWith(e.getKey() + "/")) && !open.containsAll(e.getValue()))
                throw new ApiException(HttpStatus.FORBIDDEN, "Bu modül paketinizde açık değil");
        return true;
    }
}
