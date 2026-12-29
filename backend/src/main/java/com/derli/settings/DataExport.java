package com.derli.settings;

import com.derli.security.Audit;
import com.derli.tenant.Tenants;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Firmanın bütün verisini tek dosyada verir (Ayarlar > Verilerimi indir): her tablo ayrı bir çizelge dosyası, yüklenen dosyalar ayrı klasörde.
 * Firma Derlip'ten ayrılırken ya da kendi yedeğini almak istediğinde kullanır.
 *
 * KURAL: dışa aktarım tablo listesini koddan değil veritabanının kendisinden okur. Yeni bir tablo ya da sütun eklendiğinde ayrıca
 * bir şey yazmadan dosyaya girer; eksik dışa aktarım olmaz. Dışarıda bırakılanlar yalnızca şunlardır ve hepsi burada yazılıdır:
 * {@link #SKIPPED} (firmanın verisi olmayan teknik tablolar) ve {@link #secret} (şifre, anahtar, bağlantı sırrı taşıyan sütunlar).
 * Bu iki listeye giren her şey DataExportTests'teki beklenen listeyle karşılaştırılır: yeni bir sütun kendiliğinden gizli sayılırsa
 * ya da veritabanı dışında (dosya, başka veritabanı) veri tutan yeni bir şey yazılırsa test kırılır ve karar bilerek verilir.
 * Firmanın kendi veritabanı dışında duran verisi (ana veritabanındaki destek talepleri) {@link #outside} ile eklenir.
 */
@RestController
public class DataExport {
    private final JdbcClient jdbc;
    private final Tenants tenants;
    private final Audit audit;
    private final Path dir;

    DataExport(JdbcClient jdbc, Tenants tenants, Audit audit, @Value("${derli.files-dir}") String dir) {
        this.jdbc = jdbc;
        this.tenants = tenants;
        this.audit = audit;
        this.dir = Path.of(dir);
    }

    /** Firmanın verisi olmayan tablolar: şema sürümü, süresi dolan tek kullanımlık anahtarlar, durum sayfasının sayaçları. */
    public static final Set<String> SKIPPED = Set.of("flyway_schema_history", "password_reset", "login_code", "uptime_day");

    /** Şifre, anahtar ya da bağlantı sırrı taşıyan sütun dosyaya girmez. Şifreli saklanan her şey bytea'dır. */
    public static boolean secret(String column, String type) {
        String c = column.toLowerCase(java.util.Locale.ROOT);
        return type.equals("bytea") || c.contains("password") || c.contains("secret") || c.endsWith("_hash") || c.equals("api_key") || c.equals("token") || c.endsWith("_token") || c.equals("search");
    }

    /** Tablonun dosyadaki adı; listede olmayan tablo kendi adıyla yazılır. */
    private static final Map<String, String> NAMES = Map.ofEntries(Map.entry("customer", "musteriler"), Map.entry("customer_site", "musteri-subeleri"), Map.entry("customer_contact", "musteri-yetkilileri"),
            Map.entry("ledger_entry", "cari-hareketler"), Map.entry("product", "urunler"), Map.entry("stock_move", "stok-hareketleri"), Map.entry("invoice", "faturalar"), Map.entry("invoice_line", "fatura-kalemleri"),
            Map.entry("sale_order", "satislar"), Map.entry("sale_line", "satis-kalemleri"), Map.entry("purchase", "alislar"), Map.entry("purchase_line", "alis-kalemleri"), Map.entry("supplier", "tedarikciler"),
            Map.entry("ticket", "servis-kayitlari"), Map.entry("device", "cihazlar"), Map.entry("contract", "sozlesmeler"), Map.entry("cheque", "cek-ve-senetler"), Map.entry("money_account", "kasa-ve-banka-hesaplari"),
            Map.entry("money_move", "kasa-ve-banka-hareketleri"), Map.entry("person", "calisanlar"), Map.entry("attendance", "puantaj"), Map.entry("project", "projeler"), Map.entry("task", "isler"),
            Map.entry("app_user", "kullanicilar"), Map.entry("access_role", "roller"), Map.entry("attachment", "dosya-listesi"), Map.entry("comment", "notlar"), Map.entry("activity", "kayit-gecmisi"),
            Map.entry("audit_event", "denetim-kaydi"), Map.entry("app_settings", "ayarlar"), Map.entry("definition", "tanim-listeleri"));

    public record Column(String name, String type) {}

    /** Dışa aktarılan tablolar ve sütunları; sıra tablo adına göredir. Test de bunu okur. */
    public Map<String, List<Column>> plan() {
        Map<String, List<Column>> plan = new LinkedHashMap<>();
        jdbc.sql("""
                select c.table_name, c.column_name, c.udt_name from information_schema.columns c
                join information_schema.tables t on t.table_schema = c.table_schema and t.table_name = c.table_name and t.table_type = 'BASE TABLE'
                where c.table_schema = current_schema() order by c.table_name, c.ordinal_position""")
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)}).list()
                .forEach(r -> { if (!SKIPPED.contains(r[0]) && !secret(r[1], r[2])) plan.computeIfAbsent(r[0], k -> new ArrayList<>()).add(new Column(r[1], r[2])); });
        return plan;
    }

    /** Dışarıda bırakılanlar ("tablo" ya da "tablo.sütun"); test beklenen listeyle karşılaştırır. */
    public List<String> left() {
        List<String> out = new ArrayList<>();
        jdbc.sql("""
                select c.table_name, c.column_name, c.udt_name from information_schema.columns c
                join information_schema.tables t on t.table_schema = c.table_schema and t.table_name = c.table_name and t.table_type = 'BASE TABLE'
                where c.table_schema = current_schema() order by c.table_name, c.ordinal_position""")
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)}).list()
                .forEach(r -> { if (SKIPPED.contains(r[0])) { if (!out.contains(r[0])) out.add(r[0]); } else if (secret(r[1], r[2]) && !r[1].equals("search")) out.add(r[0] + "." + r[1]); });
        return out;
    }

    @GetMapping("/api/export/summary")
    Map<String, Object> summary() {
        var plan = plan();
        long files = jdbc.sql("select count(*) from attachment").query(Long.class).single();
        long bytes = jdbc.sql("select coalesce(sum(size), 0) from attachment").query(Long.class).single();
        return Map.of("tables", plan.size(), "files", files, "bytes", bytes);
    }

    @GetMapping("/api/export/all")
    void all(HttpServletResponse res) throws IOException {
        audit.log("Dışa aktarım", "Bütün veri indirildi");
        String firm = Tenants.current() == null ? "derlip" : Tenants.current();
        res.setContentType("application/zip");
        res.setHeader("Content-Disposition", "attachment; filename=\"" + firm + "-veriler-" + java.time.LocalDate.now() + ".zip\"");
        try (ZipOutputStream zip = new ZipOutputStream(res.getOutputStream(), StandardCharsets.UTF_8)) {
            var plan = plan();
            StringBuilder index = new StringBuilder("Derlip veri dışa aktarımı\r\nTarih: " + java.time.LocalDateTime.now().withNano(0) + "\r\n\r\n"
                    + "Bu arşiv firmanızın Derlip'teki bütün kayıtlarını içerir. \"tablolar\" klasöründeki her dosya bir kayıt türüdür; Excel ya da benzeri bir programla açılır "
                    + "(ayraç noktalı virgül, kodlama UTF-8). İlk satır sütun adlarıdır; kayıtlar birbirine \"id\" ve \"..._id\" sütunlarıyla bağlanır.\r\n"
                    + "\"dosyalar\" klasöründe kayıtlara eklediğiniz dosyalar durur; hangi dosyanın hangi kayda ait olduğu tablolar/dosya-listesi dosyasındadır.\r\n"
                    + "Şifreler ve bağlantı anahtarları (entegratör, pazaryeri, e-posta hesabı şifreleri) güvenlik nedeniyle arşive konmaz.\r\n\r\nDosyalar ve satır sayıları:\r\n");
            for (var e : plan.entrySet()) {
                String name = "tablolar/" + (NAMES.containsKey(e.getKey()) ? NAMES.get(e.getKey()) + " (" + e.getKey() + ")" : e.getKey()) + ".csv";
                zip.putNextEntry(new ZipEntry(name));
                long rows = table(zip, jdbc, e.getKey(), e.getValue(), "");
                zip.closeEntry();
                index.append(name).append(": ").append(rows).append("\r\n");
            }
            outside(zip, index);
            attachments(zip, index);
            zip.putNextEntry(new ZipEntry("OKUBENI.txt"));
            zip.write(index.toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }

    /** Firmanın kendi veritabanı dışında duran verisi: Derlip'e yazdığı destek talepleri ana veritabanındadır. */
    private void outside(ZipOutputStream zip, StringBuilder index) throws IOException {
        String firm = Tenants.current();
        if (!tenants.enabled() || firm == null) return;
        JdbcClient base = JdbcClient.create(tenants.base());
        for (String[] t : new String[][] {{"support_ticket", "where tenant = '" + firm.replace("'", "") + "'"}, {"support_reply", "where ticket_id in (select id from support_ticket where tenant = '" + firm.replace("'", "") + "')"}}) {
            List<Column> cols = base.sql("select column_name, udt_name from information_schema.columns where table_schema = current_schema() and table_name = :t order by ordinal_position").param("t", t[0])
                    .query((rs, n) -> new Column(rs.getString(1), rs.getString(2))).list().stream().filter(c -> !secret(c.name(), c.type())).toList();
            if (cols.isEmpty()) continue;
            String name = "tablolar/derlipe-yazdiklarimiz (" + t[0] + ").csv";
            zip.putNextEntry(new ZipEntry(name));
            long rows = table(zip, base, t[0], cols, t[1]);
            zip.closeEntry();
            index.append(name).append(": ").append(rows).append("\r\n");
        }
    }

    private void attachments(ZipOutputStream zip, StringBuilder index) throws IOException {
        Path root = Tenants.files(dir);
        long[] count = {0, 0};
        List<String[]> files = jdbc.sql("select id, name, storage_key from attachment order by id").query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)}).list();
        for (String[] f : files) {
            Path p = root.resolve(f[2]);
            if (!Files.isRegularFile(p)) { count[1]++; continue; }
            zip.putNextEntry(new ZipEntry("dosyalar/" + f[0] + "-" + f[1].replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_")));
            Files.copy(p, zip);
            zip.closeEntry();
            count[0]++;
        }
        index.append("dosyalar/: ").append(count[0]).append(" dosya").append(count[1] > 0 ? " (" + count[1] + " dosya diskte bulunamadı)" : "").append("\r\n");
    }

    /** Tabloyu satır satır yazar; bütün tablo belleğe alınmaz. Excel Türkçe harfleri tanısın diye dosya başına işaret konur. */
    private static long table(ZipOutputStream zip, JdbcClient db, String table, List<Column> cols, String where) throws IOException {
        Writer w = new OutputStreamWriter(zip, StandardCharsets.UTF_8);
        w.write('\uFEFF');
        w.write(String.join(";", cols.stream().map(Column::name).toList()) + "\r\n");
        long[] rows = {0};
        boolean hasId = cols.stream().anyMatch(c -> c.name().equals("id"));
        // Tablo ve sütun adları veritabanının kendi kataloğundan gelir, yine de tırnak içinde yazılır
        String sql = "select " + String.join(", ", cols.stream().map(c -> "\"" + c.name() + "\"").toList()) + " from \"" + table + "\" " + where + (hasId ? " order by id" : "");
        db.sql(sql).query(rs -> {
            StringBuilder line = new StringBuilder();
            for (int i = 1; i <= cols.size(); i++) {
                String v = rs.getString(i);
                if (i > 1) line.append(';');
                if (v == null) continue;
                // Formül sanılmasın: = + - @ ile başlayan metnin önüne tek tırnak
                if (!v.isEmpty() && "=+@".indexOf(v.charAt(0)) >= 0) v = "'" + v;
                line.append(v.matches("(?s).*[;\"\\r\\n].*") ? "\"" + v.replace("\"", "\"\"") + "\"" : v);
            }
            try {
                w.write(line.append("\r\n").toString());
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            rows[0]++;
        });
        w.flush();
        return rows[0];
    }
}
