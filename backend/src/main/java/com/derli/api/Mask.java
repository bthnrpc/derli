package com.derli.api;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sorunun içinde yapay zekâya gitmeyecek yerler. Kullanıcı gitmesini istemediği sözü [[ ]] içine alır (ekranda "Gizle" düğmesi);
 * telefon, e-posta, kimlik ya da vergi numarası ve IBAN'a benzeyenler kendiliğinden gizlenir.
 * Gizlenen yer yapay zekâya GIZLI_1, GIZLI_2 diye gider. Yapay zekâ bu sözü arama alanına yazarsa Derlip aramadan önce asıl sözü geri koyar;
 * araç sonuçlarında asıl söz geçiyorsa yine gizlenir, cevap kullanıcıya gösterilirken geri konur. Eşleme yalnızca o isteğin içinde yaşar.
 */
final class Mask {
    private static final Pattern MARKED = Pattern.compile("\\[\\[(.+?)]]");
    private static final List<Pattern> AUTO = List.of(
            Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"),
            Pattern.compile("\\bTR\\d{2}(?: ?\\d{4}){5} ?\\d{2}\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("(?<!\\d)(?:\\+?90[ -]?)?0?\\(?[2-5]\\d{2}\\)?[ -]?\\d{3}[ -]?\\d{2}[ -]?\\d{2}(?!\\d)"),
            Pattern.compile("(?<!\\d)\\d{10,11}(?!\\d)"));

    /** {yer tutucu, asıl söz} */
    private final List<String[]> pairs = new ArrayList<>();
    /** Kullanıcının kendi cümlesinde gizlenen sözler (işaretlediği ve kendiliğinden yakalanan numara, e-posta): kayıtlarda karşılığı aranır. */
    private final List<String> typed = new ArrayList<>();
    /** Yapay zekâya gidecek cümle. */
    final String question;

    private Mask(String question) {
        this.question = question;
    }

    private String holder(String original) {
        String o = original.trim();
        for (String[] p : pairs) if (norm(p[1]).equals(norm(o))) return p[0];
        String h = "GIZLI_" + (pairs.size() + 1);
        pairs.add(new String[] {h, o});
        return h;
    }

    static Mask of(String raw) {
        return of(raw, List.of());
    }

    /** always: firmanın "her zaman gizle" dediği sözler; soruda geçmese de eşlemeye girer ki araç sonuçlarında geçtiği yerde gizlensin. */
    static Mask of(String raw, List<String> always) {
        Mask m = new Mask(null);
        for (String w : always) if (w != null && w.trim().length() >= 2) m.holder(w);
        StringBuilder out = new StringBuilder();
        Matcher marked = MARKED.matcher(raw);
        while (marked.find()) {
            if (!marked.group(1).isBlank()) m.typed.add(marked.group(1).trim());
            marked.appendReplacement(out, marked.group(1).isBlank() ? "" : m.holder(marked.group(1)));
        }
        marked.appendTail(out);
        String text = m.hide(out.toString());
        for (Pattern p : AUTO) {
            StringBuilder next = new StringBuilder();
            Matcher a = p.matcher(text);
            while (a.find()) {
                m.typed.add(a.group().trim());
                a.appendReplacement(next, m.holder(a.group()));
            }
            a.appendTail(next);
            text = next.toString();
        }
        Mask done = new Mask(text);
        done.pairs.addAll(m.pairs);
        done.typed.addAll(m.typed);
        return done;
    }

    /** Gizlenen asıl sözler (yalnızca kullanıcının kendi ekranına döner). */
    List<String> hidden() {
        return pairs.stream().map(x -> x[1]).toList();
    }

    List<String> typed() {
        return List.copyOf(typed);
    }

    boolean any() {
        return !pairs.isEmpty();
    }

    /** Kullanıcının yazdığı haliyle, işaretler olmadan (kayıt ve ekran için). */
    static String plain(String raw) {
        return MARKED.matcher(raw).replaceAll("$1");
    }

    /** Büyük küçük harf ve Türkçe harf farkını siler; uzunluk değişmez (konumlar asıl metinle aynı kalır). */
    static String norm(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            out.append(switch (c) {
                case 'İ', 'I', 'ı', 'î', 'Î' -> 'i';
                case 'Ş', 'ş' -> 's';
                case 'Ğ', 'ğ' -> 'g';
                case 'Ü', 'ü', 'û', 'Û' -> 'u';
                case 'Ö', 'ö' -> 'o';
                case 'Ç', 'ç' -> 'c';
                case 'â', 'Â' -> 'a';
                default -> Character.toLowerCase(c);
            });
        }
        return out.toString();
    }

    /** Metinde asıl söz geçiyorsa yer tutucuya çevirir (yapay zekâya gidecek her metin için). "cinar" yazılmış "Çınar" da yakalanır. */
    String hide(String text) {
        if (text == null || pairs.isEmpty()) return text;
        List<String[]> longest = new ArrayList<>(pairs);
        longest.sort((x, y) -> y[1].length() - x[1].length());
        for (String[] p : longest) {
            String needle = norm(p[1]);
            if (needle.isBlank()) continue;
            StringBuilder out = new StringBuilder();
            String hay = norm(text);
            int from = 0, at;
            while ((at = hay.indexOf(needle, from)) >= 0) {
                out.append(text, from, at).append(p[0]);
                from = at + needle.length();
            }
            text = out.append(text.substring(from)).toString();
        }
        return text;
    }

    private static final tools.jackson.databind.ObjectMapper JSON = new tools.jackson.databind.ObjectMapper();
    /** Değeri bir ad olan alanlar (alan adının sonu): cevap yazan kipte bu alanların değeri yapay zekâya takma adla gider. */
    private static final List<String> NAME_KEYS = List.of("title", "alias", "firmgroupname", "referrername", "wonbyname", "technicianname", "createdby", "contactname", "fullname", "username", "sitename", "owner");
    /** Satırı ya da sütunu ad olan rapor boyutları. */
    private static final List<String> NAME_DIMS = List.of("Müşteri", "Müşteri ya da aday", "Tedarikçi", "Teknisyen", "Açan", "İlgilenen", "Giren", "Sorumlu", "Yapan", "Firma grubu");

    /**
     * Araç sonucundaki bütün adları (müşteri, tedarikçi, çalışan, firma grubu) yer tutucuya çevirir; şirket adıyla şahıs adı ayırt edilemediği için hepsi gizlenir.
     * Yapay zekâ kimin kim olduğunu bilmeden sayıları görür; cevap kullanıcıya gösterilirken adlar geri konur.
     */
    String alias(String jsonText) {
        try {
            return hide(JSON.writeValueAsString(alias(JSON.readValue(jsonText, Object.class))));
        } catch (RuntimeException e) {
            return hide(jsonText);
        }
    }

    private Object alias(Object v) {
        if (v instanceof Map<?, ?> m) {
            Map<Object, Object> out = new LinkedHashMap<>();
            for (var e : m.entrySet()) {
                String key = String.valueOf(e.getKey()), low = key.toLowerCase(java.util.Locale.ROOT);
                Object val = e.getValue();
                boolean names = (key.equals("rows") && NAME_DIMS.contains(String.valueOf(m.get("rowName")))) || (key.equals("cols") && NAME_DIMS.contains(String.valueOf(m.get("colName"))));
                if (names && val instanceof List<?> l) out.put(e.getKey(), l.stream().map(x -> x instanceof String s && real(s) ? (Object) holder(s) : x).toList());
                else if (val instanceof String s && real(s) && NAME_KEYS.stream().anyMatch(low::endsWith)) out.put(e.getKey(), holder(s));
                else out.put(e.getKey(), alias(val));
            }
            return out;
        }
        if (v instanceof List<?> l) return l.stream().map(this::alias).toList();
        return v;
    }

    private static boolean real(String s) {
        return s.trim().length() >= 2 && !s.equals("(boş)") && !s.startsWith("GIZLI_");
    }

    /** Yer tutucuları asıl söze çevirir (yapay zekâdan gelen her metin için). */
    String show(String text) {
        if (text == null || pairs.isEmpty()) return text;
        // Büyük numara önce: GIZLI_12, GIZLI_1 ile karışmasın
        for (int i = pairs.size() - 1; i >= 0; i--) text = text.replace(pairs.get(i)[0], pairs.get(i)[1]);
        return text;
    }

    @SuppressWarnings("unchecked")
    <T> T show(T value) {
        if (value instanceof String s) return (T) show(s);
        if (value instanceof Map<?, ?> m) {
            Map<Object, Object> out = new LinkedHashMap<>();
            m.forEach((k, v) -> out.put(k, show(v)));
            return (T) out;
        }
        if (value instanceof List<?> l) return (T) l.stream().map(this::show).toList();
        return value;
    }

    static final String NOTE = """

            Soruda GIZLI_1, GIZLI_2 gibi sözler geçebilir. Bunlar kullanıcının sana göstermek istemediği adlar ya da numaralardır.
            Onları olduğu gibi kullan: arama sözüne aynen yaz, cevapta aynen geç. Ne olduklarını tahmin etmeye çalışma, kullanıcıya da sorma.
            """;
}
