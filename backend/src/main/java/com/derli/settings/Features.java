package com.derli.settings;

import com.derli.common.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * Uygulama içi özellikler (24 Aralık 2026; Odoo'da uygulamanın ayarlarındaki kutucukların karşılığı): bir uygulamanın açılıp kapatılabilen parçası.
 * Uygulama olacak kadar büyük olmayan ama her firmanın istemediği şeyler özellik olur (fiyat listesi, sevk irsaliyesi); Mağaza beş on büyük
 * uygulamayla sade kalır. Özellik, sahibi olan uygulama açıkken ve firma açtıysa geçerlidir; satırı olmayan özellik kapalıdır.
 * Yeni özellik CATALOG'a sahibiyle yazılır; ekranda `me.features.includes(...)`, sunucuda `features.require(...)`.
 */
@RestController
@RequestMapping("/api/features")
@RequiredArgsConstructor
public class Features {
    public static final String FIYAT_LISTESI = "fiyat-listesi", SEVK = "sevk", DEPO = "depo", SERI = "seri";

    public record Def(String key, String module, String name, String desc) {}
    public static final List<Def> CATALOG = List.of(
            new Def(FIYAT_LISTESI, Modules.SATIS, "Fiyat listeleri", "Müşteriye, adede ve tarihe göre özel fiyat ve indirim"),
            new Def(SEVK, Modules.STOK, "Sevk irsaliyesi", "Satışın parça parça teslimi ve irsaliye çıktısı; üründe raf yeri"),
            new Def(DEPO, Modules.STOK, "Depolar", "Şubenin içinde birden çok stok yeri: mağaza, arka depo, servis aracı; depolar arası transfer ve depo sayımı"),
            new Def(SERI, Modules.STOK, "Seri ve parti izleme", "Ürünü seri numarasıyla ya da parti ve son kullanma tarihiyle izleme; hangisinin kime gittiği"));
    private static final String CACHE = "derli.acik-ozellikler";

    private final JdbcClient jdbc;
    private final Modules modules;

    public record Row(String key, String module, String name, String desc, boolean available, boolean open) {}
    public record Toggle(@NotNull Boolean open) {}

    /** Açık özellikler; istek başına bir kez okunur. */
    @SuppressWarnings("unchecked")
    public Set<String> open() {
        RequestAttributes req = RequestContextHolder.getRequestAttributes();
        if (req != null && req.getAttribute(CACHE, RequestAttributes.SCOPE_REQUEST) instanceof Set<?> known) return (Set<String>) known;
        Set<String> chosen = new HashSet<>(jdbc.sql("select key from feature_choice where open").query(String.class).list());
        Set<String> out = new LinkedHashSet<>();
        for (Def d : CATALOG) if (chosen.contains(d.key()) && modules.has(d.module())) out.add(d.key());
        if (req != null) req.setAttribute(CACHE, out, RequestAttributes.SCOPE_REQUEST);
        return out;
    }

    public boolean has(String key) {
        return open().contains(key);
    }

    public void require(String key) {
        if (!has(key)) throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN, "Bu özellik açık değil (Mağaza, Uygulamalarım)");
    }

    @GetMapping
    List<Row> list() {
        Set<String> open = open();
        return CATALOG.stream().map(d -> new Row(d.key(), d.module(), d.name(), d.desc(), modules.has(d.module()), open.contains(d.key()))).toList();
    }

    @PutMapping("/{key}")
    List<Row> set(@PathVariable String key, @Valid @RequestBody Toggle in) {
        Def d = CATALOG.stream().filter(x -> x.key().equals(key)).findFirst().orElseThrow(() -> ApiException.notFound("Özellik"));
        if (in.open() && !modules.has(d.module())) throw ApiException.rule(d.name() + " için önce " + Modules.def(d.module()).name() + " uygulaması açılmalı");
        jdbc.sql("insert into feature_choice (key, open) values (:k, :o) on conflict (key) do update set open = excluded.open").param("k", key).param("o", in.open()).update();
        RequestAttributes req = RequestContextHolder.getRequestAttributes();
        if (req != null) req.removeAttribute(CACHE, RequestAttributes.SCOPE_REQUEST);
        return list();
    }
}
