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
    /** Yapay zekâya gidecek cümle. */
    final String question;

    private Mask(String question) {
        this.question = question;
    }

    private String holder(String original) {
        String o = original.trim();
        for (String[] p : pairs) if (p[1].equalsIgnoreCase(o)) return p[0];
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
        while (marked.find()) marked.appendReplacement(out, marked.group(1).isBlank() ? "" : m.holder(marked.group(1)));
        marked.appendTail(out);
        String text = m.hide(out.toString());
        for (Pattern p : AUTO) {
            StringBuilder next = new StringBuilder();
            Matcher a = p.matcher(text);
            while (a.find()) a.appendReplacement(next, m.holder(a.group()));
            a.appendTail(next);
            text = next.toString();
        }
        Mask done = new Mask(text);
        done.pairs.addAll(m.pairs);
        return done;
    }

    /** Gizlenen asıl sözler (yalnızca kullanıcının kendi ekranına döner). */
    List<String> hidden() {
        return pairs.stream().map(x -> x[1]).toList();
    }

    boolean any() {
        return !pairs.isEmpty();
    }

    /** Kullanıcının yazdığı haliyle, işaretler olmadan (kayıt ve ekran için). */
    static String plain(String raw) {
        return MARKED.matcher(raw).replaceAll("$1");
    }

    /** Metinde asıl söz geçiyorsa yer tutucuya çevirir (yapay zekâya gidecek her metin için). */
    String hide(String text) {
        if (text == null || pairs.isEmpty()) return text;
        List<String[]> longest = new ArrayList<>(pairs);
        longest.sort((x, y) -> y[1].length() - x[1].length());
        for (String[] p : longest) text = Pattern.compile(Pattern.quote(p[1]), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(text).replaceAll(p[0]);
        return text;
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
