package com.derli.tenant;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Arama motorları için: tanıtım sayfasının başlığı, açıklaması, paylaşım kartı, yapısal verisi ve betik çalıştırmayan
 * tarayıcılar için düz metni; ayrıca robots.txt ve site haritası.
 * <p>Yalnızca ortak bulutun ana adresi dizine girer. Firma adresleri ve tek firmalı kurulumlar (müşterinin kendi sunucusu)
 * arama motorlarına kapalıdır: orada görülecek tek şey giriş ekranıdır. Metinler arayüzle aynı dosyadan okunur
 * (static/tanitim.json), iki yerde ayrı ayrı yazılmaz.
 */
@RestController
@RequiredArgsConstructor
public class SeoController {
    private final Tenants tenants;
    private final PlatformController platform;
    private final SignupController signup;
    private final ObjectMapper json;
    private volatile String index;
    private volatile JsonNode content;

    /** Bu istek tanıtım sayfasının yayımlandığı adrese mi geldi? */
    private boolean showcase() {
        return tenants.enabled() && Tenants.current() == null;
    }

    private static String origin(HttpServletRequest req) {
        boolean usual = (req.getScheme().equals("https") && req.getServerPort() == 443) || (req.getScheme().equals("http") && req.getServerPort() == 80);
        return req.getScheme() + "://" + req.getServerName() + (usual ? "" : ":" + req.getServerPort());
    }

    @GetMapping(value = "/robots.txt", produces = MediaType.TEXT_PLAIN_VALUE)
    String robots(HttpServletRequest req) {
        if (!showcase()) return "User-agent: *\nDisallow: /\n";
        // Tanıtım, kayıt ve koşul sayfaları açık; programın kendisi (oturum isteyen her şey) kapalı
        return "User-agent: *\nAllow: /$\nAllow: /kayit$\nAllow: /kosullar$\nAllow: /kvkk$\nAllow: /hizmet-taahhudu$\nAllow: /veri-isleme$\nAllow: /durum$\nAllow: /assets/\nAllow: /og.png\nAllow: /icon.svg\nDisallow: /\n\nSitemap: " + origin(req) + "/sitemap.xml\n";
    }

    @GetMapping(value = "/sitemap.xml", produces = MediaType.APPLICATION_XML_VALUE)
    ResponseEntity<String> sitemap(HttpServletRequest req) {
        if (!showcase()) return ResponseEntity.notFound().build();
        var legal = platform.legal();
        List<String> paths = new ArrayList<>(List.of("/", "/kayit"));
        if (legal.terms() != null) paths.add("/kosullar");
        if (legal.privacy() != null) paths.add("/kvkk");
        if (legal.sla() != null) paths.add("/hizmet-taahhudu");
        if (legal.dpa() != null) paths.add("/veri-isleme");
        paths.add("/durum");
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
        for (String p : paths) xml.append("  <url><loc>").append(origin(req)).append(p).append("</loc></url>\n");
        return ResponseEntity.ok(xml.append("</urlset>\n").toString());
    }

    /** Arayüzün giriş sayfası; ana adreste arama motoruna göre zenginleştirilir, başka her yerde dizine kapatılır. */
    @GetMapping(value = {"/", "/giris", "/kayit", "/kosullar", "/kvkk", "/hizmet-taahhudu", "/veri-isleme", "/durum"}, produces = "text/html;charset=UTF-8")
    ResponseEntity<String> page(HttpServletRequest req) throws java.io.IOException {
        String html = index();
        if (html == null) return ResponseEntity.notFound().build();
        String path = req.getRequestURI();
        String out;
        if (!showcase() || path.equals("/giris")) out = html.replace("<title>", "<meta name=\"robots\" content=\"noindex, nofollow\" />\n    <title>");
        else out = decorate(html, content(), path, origin(req), tenants.trialDays());
        // Arayüz ilk çizimde ne göstereceğini beklemeden bilsin: yoksa önce "yükleniyor", sonra giriş ekranı, sonra tanıtım görünüp kayboluyordu
        String boot = json.writeValueAsString(Map.of("signup", signup.info(), "guest", guest())).replace("</", "<\\/");
        out = out.replace("</head>", "  <script>window.__derli = " + boot + ";</script>\n  </head>");
        return ResponseEntity.ok().cacheControl(CacheControl.noCache()).body(out);
    }

    /** Ziyaretçi giriş yapmamış mı? Oturum çerezi olup olmamasına değil, gerçekten giriş yapılıp yapılmadığına bakılır. */
    private static boolean guest() {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return auth == null || !auth.isAuthenticated() || auth instanceof org.springframework.security.authentication.AnonymousAuthenticationToken;
    }

    private String index() throws java.io.IOException {
        if (index == null) {
            var file = new ClassPathResource("static/index.html");
            if (!file.exists()) return null;
            index = file.getContentAsString(StandardCharsets.UTF_8);
        }
        return index;
    }

    private JsonNode content() throws java.io.IOException {
        if (content == null) content = json.readTree(new ClassPathResource("static/tanitim.json").getContentAsString(StandardCharsets.UTF_8));
        return content;
    }

    private static String esc(String s) {
        return HtmlUtils.htmlEscape(s, "UTF-8");
    }

    /** Başlık, açıklama, kalıcı adres, paylaşım kartı ve yapısal veri eklenir; tanıtım sayfasında gövdeye, betik çalışmayan tarayıcı için düz metin konur. */
    static String decorate(String html, JsonNode c, String path, String origin, int trialDays) {
        String description = c.get("description").asString().replace("{gun}", String.valueOf(trialDays));
        String title = switch (path) {
            case "/kayit" -> "Ücretsiz deneyin | Derlip";
            case "/kosullar" -> "Kullanım koşulları | Derlip";
            case "/kvkk" -> "Kişisel verilerin korunması | Derlip";
            case "/hizmet-taahhudu" -> "Hizmet taahhüdü | Derlip";
            case "/veri-isleme" -> "Veri işleme sözleşmesi | Derlip";
            case "/durum" -> "Sistem durumu | Derlip";
            default -> c.get("title").asString();
        };
        String url = origin + (path.equals("/") ? "/" : path);
        StringBuilder head = new StringBuilder();
        head.append("<meta name=\"robots\" content=\"index, follow, max-image-preview:large\" />\n");
        head.append("    <link rel=\"canonical\" href=\"").append(esc(url)).append("\" />\n");
        head.append("    <meta property=\"og:type\" content=\"website\" />\n    <meta property=\"og:site_name\" content=\"Derlip\" />\n    <meta property=\"og:locale\" content=\"tr_TR\" />\n");
        head.append("    <meta property=\"og:title\" content=\"").append(esc(title)).append("\" />\n");
        head.append("    <meta property=\"og:description\" content=\"").append(esc(description)).append("\" />\n");
        head.append("    <meta property=\"og:url\" content=\"").append(esc(url)).append("\" />\n");
        head.append("    <meta property=\"og:image\" content=\"").append(esc(origin)).append("/og.png\" />\n    <meta property=\"og:image:width\" content=\"1200\" />\n    <meta property=\"og:image:height\" content=\"630\" />\n");
        head.append("    <meta name=\"twitter:card\" content=\"summary_large_image\" />\n");
        String out = html.replaceFirst("<meta name=\"description\" content=\"[^\"]*\" />", java.util.regex.Matcher.quoteReplacement("<meta name=\"description\" content=\"" + esc(description) + "\" />"));
        if (path.equals("/")) {
            head.append("    <script type=\"application/ld+json\">").append(structured(c, origin, description)).append("</script>\n");
            out = out.replace("<div id=\"root\"></div>", "<div id=\"root\"></div>\n    <noscript>" + plain(c, trialDays) + "</noscript>");
        }
        return out.replaceFirst("<title>[^<]*</title>", java.util.regex.Matcher.quoteReplacement(head + "    <title>" + esc(title) + "</title>"));
    }

    /** Yapısal veri: yazılımın kendisi, yayıncısı ve sık sorulan sorular. Fiyat ve puan uydurulmaz, olmayan alan yazılmaz. */
    private static String structured(JsonNode c, String origin, String description) {
        List<Object> graph = new ArrayList<>();
        graph.add(map("@type", "Organization", "@id", origin + "/#kurum", "name", "Derlip", "url", origin + "/", "logo", origin + "/icon.svg"));
        graph.add(map("@type", "WebSite", "@id", origin + "/#site", "url", origin + "/", "name", "Derlip", "inLanguage", "tr-TR", "publisher", Map.of("@id", origin + "/#kurum")));
        List<String> features = new ArrayList<>();
        c.get("apps").forEach(a -> features.add(a.get("name").asString()));
        graph.add(map("@type", "SoftwareApplication", "name", "Derlip", "url", origin + "/", "description", description, "applicationCategory", "BusinessApplication",
                "applicationSubCategory", "ERP", "operatingSystem", "Web", "inLanguage", "tr-TR", "featureList", features, "publisher", Map.of("@id", origin + "/#kurum")));
        List<Object> questions = new ArrayList<>();
        c.get("faq").forEach(f -> questions.add(map("@type", "Question", "name", f.get("q").asString(), "acceptedAnswer", map("@type", "Answer", "text", f.get("a").asString()))));
        graph.add(map("@type", "FAQPage", "mainEntity", questions));
        // "</" betik etiketini erken kapatmasın
        return new ObjectMapper().writeValueAsString(map("@context", "https://schema.org", "@graph", graph)).replace("</", "<\\/");
    }

    private static Map<String, Object> map(Object... pairs) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put((String) pairs[i], pairs[i + 1]);
        return m;
    }

    /**
     * Betik çalıştırmayan tarayıcının ve arama motorunun okuduğu düz sayfa; arayüzdeki metinlerin aynısıdır. noscript içinde durur:
     * kök öğeye konunca sayfa açılırken bir an düz metin görünüyordu (kullanıcı, 24 Aralık 2026: "can sıkıcı").
     */
    private static String plain(JsonNode c, int trialDays) {
        StringBuilder b = new StringBuilder("<main style=\"max-width:760px;margin:0 auto;padding:48px 20px;font-family:system-ui,'Segoe UI',sans-serif;color:#10222c;line-height:1.55\">");
        b.append("<p style=\"font-weight:800;font-size:1.6rem;color:#0a3d50;margin:0 0 32px\">derlip</p>");
        b.append("<h1 style=\"font-size:2.4rem;line-height:1.1;margin:0 0 16px\">İşinizin tamamı, tek programda.</h1>");
        b.append("<p>").append(esc(c.get("lead").asString())).append("</p>");
        b.append("<p><a href=\"/kayit\">").append(trialDays).append(" gün ücretsiz deneyin</a> · <a href=\"/giris\">Giriş yap</a></p>");
        b.append("<h2>Neden Derlip</h2><ul>");
        c.get("values").forEach(v -> b.append("<li><strong>").append(esc(v.get("name").asString())).append(":</strong> ").append(esc(v.get("text").asString())).append("</li>"));
        b.append("</ul><h2>Uygulamalar</h2><ul>");
        c.get("apps").forEach(a -> b.append("<li><strong>").append(esc(a.get("name").asString())).append(":</strong> ").append(esc(a.get("text").asString())).append("</li>"));
        b.append("</ul><h2>Sektörler</h2><p>").append(esc(c.get("sectorsLead").asString())).append("</p><ul>");
        c.get("sectors").forEach(s -> b.append("<li><strong>").append(esc(s.get("name").asString())).append(":</strong> ").append(esc(s.get("text").asString())).append("</li>"));
        b.append("</ul><h2>Sık sorulan sorular</h2>");
        c.get("faq").forEach(f -> b.append("<h3>").append(esc(f.get("q").asString())).append("</h3><p>").append(esc(f.get("a").asString())).append("</p>"));
        return b.append("</main>").toString();
    }
}
