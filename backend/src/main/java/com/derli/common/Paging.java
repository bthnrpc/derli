package com.derli.common;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Sayfalı liste altyapısı. KURAL: liste ekranları bütün tabloyu indirmez; arama, süzgeç, sıralama ve gruplama sunucuda yapılır,
 * ekran sayfa sayfa ister. Yeni bir liste yazarken ucun adı ".../page" olur, {@link Page} döner ve koşullar {@link Where} ile kurulur.
 * Süzgeç seçeneklerinin yanındaki sayılar ve özet kutuları da sunucuda hesaplanıp "facets" içinde döner.
 */
public final class Paging {
    private Paging() {}

    /** rows: istenen sayfa. total: süzgece uyan bütün kayıtların sayısı. facets: süzgeç sayıları, özetler, grup sayıları. */
    public record Page<T>(List<T> rows, long total, Map<String, Object> facets) {}

    /** Sayfa boyu: verilmezse 50, en çok 500 (dışa aktarma büyük sayfalarla okur). */
    public static int size(Integer size) {
        return size == null ? 50 : Math.max(1, Math.min(size, 500));
    }

    public static long offset(Integer page, Integer size) {
        return (long) Math.max(0, page == null ? 0 : page) * size(size);
    }

    /** Sıralama: yalnızca izin verilen anahtarlar SQL'e çevrilir; bilinmeyen anahtar varsayılan sıraya düşer. */
    public static String order(Map<String, String> allowed, String sort, boolean desc, String fallback) {
        String expr = sort == null ? null : allowed.get(sort);
        return expr == null ? fallback : expr + (desc ? " desc nulls last" : " asc nulls last") + ", " + fallback;
    }

    /**
     * Türkçe karakter ve büyük küçük harf duyarsız arama koşulu. Sütunlar, tabloların saklanan "search" sütunlarıdır (V43):
     * aranacak metin kayıtla birlikte hazır durur, arama sırasında satır başına çeviri yapılmaz. Yeni bir tabloda arama gerekiyorsa
     * önce o tabloya saklanan search sütunu eklenir; tr_norm(...) ifadesi koşulun içine yazılmaz.
     */
    public static String search(String... columns) {
        String pattern = "'%' || tr_norm(cast(:q as text)) || '%'";
        return java.util.Arrays.stream(columns).map(c -> c + " like " + pattern).collect(java.util.stream.Collectors.joining(" or "));
    }

    /** Süzgeç sayıları ve özetler yalnızca ilk sayfada hesaplanır; "daha fazla göster" aynı taramaları yinelemez. */
    public static boolean first(Integer page) {
        return page == null || page <= 0;
    }

    /**
     * Koşulları ve parametrelerini birlikte taşır; aynı koşul kümesi hem sayfa hem sayım hem özet sorgusunda kullanılır.
     * Değerler her zaman parametre olarak bağlanır; yalnızca kodda sabit yazılan SQL parçaları metne eklenir.
     */
    public static final class Where {
        private final List<String> parts = new ArrayList<>();
        private final Map<String, Object> params = new LinkedHashMap<>();

        /** Parametresiz koşul (sabit SQL). */
        public Where and(String sql) {
            if (sql != null && !sql.isBlank()) parts.add(sql);
            return this;
        }

        /** Tek parametreli koşul; sql içinde parametre :ad olarak geçer. */
        public Where and(String sql, String name, Object value) {
            parts.add(sql);
            params.put(name, value);
            return this;
        }

        /** Değer boş değilse koşul eklenir. */
        public Where when(Object value, String sql, String name) {
            if (value != null && !(value instanceof String s && s.isBlank())) and(sql, name, value);
            return this;
        }

        public Where param(String name, Object value) {
            params.put(name, value);
            return this;
        }

        public Where copy() {
            Where w = new Where();
            w.parts.addAll(parts);
            w.params.putAll(params);
            return w;
        }

        /** " where a and b" ya da koşul yoksa boş metin. */
        public String sql() {
            return parts.isEmpty() ? "" : " where " + String.join(" and ", parts.stream().map(p -> "(" + p + ")").toList());
        }

        public JdbcClient.StatementSpec bind(JdbcClient.StatementSpec spec) {
            for (var e : params.entrySet()) spec = spec.param(e.getKey(), e.getValue());
            return spec;
        }
    }

    /**
     * Firmanın tanımladığı alanlara göre süzme: istek parametrelerinde "x12=Değer" biçiminde gelir (12 alanın numarası).
     * idColumn kaydın kimlik sütunudur (ör. "t.id"). Alan numarası sayı olduğu doğrulanıp metne yazılır, değer parametredir.
     */
    public static void extra(Where where, Map<String, String> request, String idColumn) {
        for (var e : request.entrySet()) {
            if (!e.getKey().matches("x\\d{1,9}") || e.getValue() == null || e.getValue().isBlank()) continue;
            String field = e.getKey().substring(1);
            where.and("exists (select 1 from custom_value v where v.field_id = " + field + " and v.entity_id = " + idColumn + " and v.value = :" + e.getKey() + ")", e.getKey(), e.getValue());
        }
    }

    /** "x12" gruplama anahtarı için kaydın o alandaki değerini veren SQL ifadesi; anahtar bu biçimde değilse null. */
    public static String extraExpr(String key, String idColumn) {
        return key != null && key.matches("x\\d{1,9}") ? "(select v.value from custom_value v where v.field_id = " + key.substring(1) + " and v.entity_id = " + idColumn + ")" : null;
    }

    /** Sayfadaki kayıtların tanımlı alan değerleri: kayıt no → (alan no → değer). Listede sütun olarak gösterilir. */
    public static Map<Long, Map<Long, String>> extraValues(JdbcClient jdbc, String entity, List<Long> ids) {
        Map<Long, Map<Long, String>> out = new LinkedHashMap<>();
        if (ids.isEmpty()) return out;
        jdbc.sql("select v.entity_id, v.field_id, v.value from custom_value v join custom_field f on f.id = v.field_id where f.entity = :e and f.active and v.entity_id in (:ids)")
                .param("e", entity).param("ids", ids).query((rs, n) -> out.computeIfAbsent(rs.getLong(1), k -> new LinkedHashMap<>()).put(rs.getLong(2), rs.getString(3))).list();
        return out;
    }

    /** Grup sayıları: gruplama ifadesinin her değeri için kayıt sayısı (anahtar boşsa ""). */
    public static Map<String, Long> groups(JdbcClient jdbc, String from, Where where, String expr) {
        Map<String, Long> out = new LinkedHashMap<>();
        where.bind(jdbc.sql("select coalesce(cast(" + expr + " as text), '') as k, count(*) " + from + where.sql() + " group by 1")).query((rs, n) -> out.put(rs.getString(1), rs.getLong(2))).list();
        return out;
    }
}
