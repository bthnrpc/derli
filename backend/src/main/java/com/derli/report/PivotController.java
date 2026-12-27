package com.derli.report;

import com.derli.common.ApiException;
import com.derli.common.BranchScope;
import com.derli.security.Access;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import com.derli.settings.Modules;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Kullanıcının kurduğu rapor (Odoo'daki pivot görünümün sade hali): kaynak seçilir (satışlar, servis kayıtları, alışlar...), satıra ve istenirse
 * sütuna bir boyut, hücreye bir ölçü konur; tarih aralığı ve süzgeç verilir. Sonuç sunucuda tek sorguyla toplanır.
 * Kullanıcı serbest SQL yazmaz: boyutlar ve ölçüler koddaki katalogdan (SOURCES) gelir, yalnızca yetkisi olan kaynak sunulur.
 * Tanımlı alanlar (seçimli, metin, onay) kaynağın kaydına bağlıysa kendiliğinden boyut olur. Rapor tanımı kaydedilir ve paylaşılabilir.
 * Yeni uygulama kendi kaynağını SOURCES'a ekler; ekran kendiliğinden görür.
 */
@RestController
@RequestMapping("/api/pivot")
@RequiredArgsConstructor
public class PivotController {
    private static final int MAX_ROWS = 300, MAX_COLS = 40;

    public record Dim(String key, String name, String sql) {}
    /** money: tutar olarak gösterilir. perm: bu özel izin yoksa ölçü sunulmaz (maliyet gibi). */
    public record Measure(String key, String name, String sql, boolean money, String perm) {}
    /** module, area, perm: kaynağı kimin göreceği. date: tarih aralığının uygulandığı ifade (boşsa tarih sorulmaz). branch: şube süzgecinin sütunu. extra: tanımlı alanların varlığı ve kaydın kimliği. */
    public record Source(String key, String name, String module, String area, String perm, String from, String where, String date, String branch, String extraEntity, String extraId, List<Dim> dims, List<Measure> measures) {}

    private static Dim d(String key, String name, String sql) {
        return new Dim(key, name, sql);
    }

    private static Measure m(String key, String name, String sql, boolean money) {
        return new Measure(key, name, sql, money, null);
    }

    private static List<Dim> time(String date, Dim... more) {
        List<Dim> out = new ArrayList<>(List.of(more));
        out.add(d("ay", "Ay", "to_char(" + date + ", 'YYYY-MM')"));
        out.add(d("yil", "Yıl", "to_char(" + date + ", 'YYYY')"));
        out.add(d("ceyrek", "Çeyrek", "to_char(" + date + ", 'YYYY-\"Ç\"Q')"));
        out.add(d("haftagunu", "Haftanın günü", "to_char(" + date + ", 'ID') || ' ' || (array['Pazartesi','Salı','Çarşamba','Perşembe','Cuma','Cumartesi','Pazar'])[extract(isodow from " + date + ")::int]"));
        return out;
    }

    private static final String CUSTOMER_TYPE = "(select name from definition where id = c.group_id)", CUSTOMER_SOURCE = "(select name from definition where id = c.source_id)", BRANCH = "(select name from branch where id = %s)";
    private static final String SALE_STATUS = "case s.status when 'CONFIRMED' then 'Fatura bekliyor' when 'DONE' then 'Cari satış' when 'QUOTE' then 'Teklif' else 'İptal' end";
    private static final String USE = "case l.use_kind when 'STOCK' then 'Stoğa' when 'CONSUME' then 'Birimin kullanımına' when 'ASSET' then 'Demirbaş' else 'Bir iş için' end";
    private static final String MOVE = "case m.type when 'PURCHASE' then 'Alış' when 'SALE' then 'Satış' when 'SERVICE' then 'Servis' when 'RETURN' then 'İade' when 'COUNT' then 'Sayım' when 'TRANSFER' then 'Transfer' when 'RENTAL' then 'Kiralama' else 'Üretim' end";

    public static final List<Source> SOURCES = List.of(
            new Source("satis", "Satışlar", Modules.SATIS, Access.SATIS, null, "sale_order s join customer c on c.id = s.customer_id", "s.status in ('CONFIRMED','DONE')", "s.order_date", "s.branch_id", "CUSTOMER", "c.id",
                    time("s.order_date", d("musteri", "Müşteri", "c.title"), d("sehir", "Şehir", "c.city"), d("musteri_turu", "Müşteri türü", CUSTOMER_TYPE), d("edinme", "Edinme şekli", CUSTOMER_SOURCE), d("durum", "Durum", SALE_STATUS),
                            d("kaynak", "Nereden geldi", "case s.source_kind when 'SERVICE' then 'Servis' else 'Satış' end"), d("acan", "Açan", "s.created_by"), d("sube", "Şube", BRANCH.formatted("s.branch_id"))),
                    List.of(m("tutar", "Tutar (KDV hariç)", "sum(s.net)", true), m("adet", "Satış sayısı", "count(*)", false), m("ortalama", "Ortalama satış", "avg(s.net)", true), m("kdvli", "Tutar (KDV dahil)", "sum(s.total)", true))),
            new Source("satis_kalem", "Satılan ürünler", Modules.SATIS, Access.SATIS, null, "sale_order_line l join sale_order s on s.id = l.order_id join customer c on c.id = s.customer_id left join product p on p.id = l.product_id",
                    "s.status in ('CONFIRMED','DONE')", "s.order_date", "s.branch_id", null, null,
                    time("s.order_date", d("urun", "Ürün ya da hizmet", "coalesce(p.name, l.description)"), d("urun_turu", "Ürün türü", "(select name from definition where id = p.type_id)"), d("musteri", "Müşteri", "c.title"), d("sehir", "Şehir", "c.city"),
                            d("musteri_turu", "Müşteri türü", CUSTOMER_TYPE)),
                    List.of(m("tutar", "Tutar (KDV hariç)", "sum(l.net)", true), m("miktar", "Miktar", "sum(l.qty)", false), new Measure("kar", "Kâr (tutar - maliyet)", "sum(l.net - l.qty * coalesce(l.unit_cost, 0))", true, "stok.maliyet"))),
            new Source("fatura", "Faturalar", Modules.SATIS, Access.SATIS, null, "invoice i join customer c on c.id = i.customer_id", "i.status = 'ISSUED'", "i.issue_date", "i.branch_id", "CUSTOMER", "c.id",
                    time("i.issue_date", d("musteri", "Müşteri", "c.title"), d("sehir", "Şehir", "c.city"), d("musteri_turu", "Müşteri türü", CUSTOMER_TYPE), d("kaynak", "Kaynak", "case i.source when 'SERVICE' then 'Servis' when 'CONTRACT' then 'Sözleşme' else 'Satış' end"),
                            d("sube", "Şube", BRANCH.formatted("i.branch_id"))),
                    List.of(m("net", "Tutar (KDV hariç)", "sum(i.net)", true), m("adet", "Fatura sayısı", "count(*)", false), m("kdv", "KDV", "sum(i.vat)", true), m("odenecek", "Ödenecek", "sum(i.payable)", true))),
            new Source("tahsilat", "Tahsilatlar", null, Access.MUSTERI, "musteri.cari", "ledger_entry e join customer c on c.id = e.customer_id", "e.type = 'PAYMENT' and not exists (select 1 from ledger_entry x where x.reversal_of = e.id)", "e.entry_date", null, "CUSTOMER", "c.id",
                    time("e.entry_date", d("musteri", "Müşteri", "c.title"), d("yontem", "Ödeme yöntemi", "e.method"), d("sehir", "Şehir", "c.city"), d("giren", "Giren", "e.created_by")),
                    List.of(m("tutar", "Tahsil edilen", "sum(e.credit)", true), m("adet", "Tahsilat sayısı", "count(*)", false))),
            new Source("musteri", "Müşteriler", null, Access.MUSTERI, null, "customer c", "c.active", null, null, "CUSTOMER", "c.id",
                    List.of(d("sehir", "Şehir", "c.city"), d("ilce", "İlçe", "c.district"), d("musteri_turu", "Müşteri türü", CUSTOMER_TYPE), d("edinme", "Edinme şekli", CUSTOMER_SOURCE), d("grup", "Firma grubu", "(select name from firm_group where id = c.firm_group_id)")),
                    List.of(m("adet", "Müşteri sayısı", "count(*)", false))),
            new Source("servis", "Servis kayıtları", Modules.SERVIS, Access.SERVIS, "servis.hepsi",
                    "ticket t join customer c on c.id = t.customer_id left join app_user u on u.id = t.technician_id left join ticket_state st on st.id = t.state_id left join device dv on dv.id = t.device_id", "t.status <> 'CANCELLED'", "t.opened_at::date", "t.branch_id", "TICKET", "t.id",
                    time("t.opened_at::date", d("musteri", "Müşteri", "c.title"), d("teknisyen", "Teknisyen", "u.full_name"), d("durum", "Durum", "st.name"), d("tur", "Servis türü", "(select name from definition where id = t.type_id)"),
                            d("ariza", "Arıza grubu", "(select name from definition where id = t.fault_group_id)"), d("yer", "Nerede", "case t.place when 'ON_SITE' then 'Yerinde' when 'CARRY_IN' then 'Atölyeye geldi' else 'Alınıp getirildi' end"),
                            d("oncelik", "Öncelik", "case t.priority when 'URGENT' then 'Acil' else 'Normal' end"), d("marka", "Marka", "dv.brand"), d("model", "Model", "concat_ws(' ', dv.brand, dv.model)"), d("sehir", "Şehir", "c.city"),
                            d("kapsam", "Kapsam", "case t.coverage when 'WARRANTY' then 'Garanti' when 'CONTRACT' then 'Sözleşme' else 'Ücretli' end"), d("sube", "Şube", BRANCH.formatted("t.branch_id"))),
                    List.of(m("adet", "Kayıt sayısı", "count(*)", false), m("sure", "Ortalama kapanma süresi (gün)", "avg(extract(epoch from (t.completed_at - t.opened_at)) / 86400) filter (where t.completed_at is not null)", false),
                            m("acik", "Açık kayıt", "count(*) filter (where t.status in ('OPEN','IN_PROGRESS','WAITING_PART'))", false))),
            new Source("alis", "Alışlar", Modules.SATINALMA, Access.SATINALMA, null,
                    "purchase_line l join purchase p on p.id = l.purchase_id join supplier s on s.id = p.supplier_id left join product pr on pr.id = l.product_id", "p.status = 'POSTED'", "p.doc_date", "p.branch_id", null, null,
                    time("p.doc_date", d("tedarikci", "Tedarikçi", "s.title"), d("urun", "Ne alındı", "coalesce(pr.name, l.description)"), d("gider", "Gider türü", "(select name from definition where id = l.expense_type_id)"), d("nereye", "Nereye gitti", USE),
                            d("birim", "Birim", "(select name from department where id = l.department_id)"), d("butce", "Bütçe", "(select name from budget where id = l.budget_id)"), d("sube", "Şube", BRANCH.formatted("p.branch_id"))),
                    List.of(m("tutar", "Tutar (KDV hariç)", "sum(l.net)", true), m("miktar", "Miktar", "sum(l.qty)", false), m("adet", "Alış sayısı", "count(distinct p.id)", false))),
            new Source("stok", "Stok hareketleri", Modules.STOK, Access.STOK, null, "stock_move m join product p on p.id = m.product_id", null, "m.created_at::date", "m.branch_id", null, null,
                    time("m.created_at::date", d("urun", "Ürün", "p.name"), d("urun_turu", "Ürün türü", "(select name from definition where id = p.type_id)"), d("islem", "İşlem", MOVE), d("yapan", "Yapan", "m.created_by"),
                            d("depo", "Depo", "(select name from warehouse where id = m.warehouse_id)"), d("sube", "Şube", BRANCH.formatted("m.branch_id"))),
                    List.of(m("giris", "Giren miktar", "coalesce(sum(m.qty) filter (where m.qty > 0), 0)", false), m("cikis", "Çıkan miktar", "coalesce(-sum(m.qty) filter (where m.qty < 0), 0)", false), m("adet", "Hareket sayısı", "count(*)", false),
                            new Measure("deger", "Değer (miktar x maliyet)", "sum(m.qty * m.unit_cost)", true, "stok.maliyet"))),
            new Source("firsat", "Fırsatlar", Modules.FIRSAT, Access.FIRSAT, "firsat.hepsi", "lead l left join customer c on c.id = l.customer_id left join app_user u on u.id = l.owner_user_id", null, "l.created_at::date", null, null, null,
                    time("l.created_at::date", d("asama", "Aşama", "(select name from definition where id = l.stage_id)"), d("durum", "Durum", "case l.status when 'OPEN' then 'Açık' when 'WON' then 'Kazanıldı' else 'Kaybedildi' end"),
                            d("sorumlu", "Sorumlu", "u.full_name"), d("kaynak", "Nereden geldi", "(select name from definition where id = l.source_id)"), d("neden", "Kaybetme nedeni", "(select name from definition where id = l.lost_reason_id)"),
                            d("kim", "Müşteri ya da aday", "coalesce(c.title, l.company_name, l.contact_name)")),
                    List.of(m("adet", "Fırsat sayısı", "count(*)", false), m("beklenen", "Beklenen tutar", "sum(l.expected_amount)", true), m("agirlikli", "Olasılıkla tutar", "sum(l.expected_amount * l.probability / 100.0)", true))),
            new Source("destek", "Destek talepleri", Modules.DESTEK, Access.DESTEK, null, "help_request h left join customer c on c.id = h.customer_id left join app_user u on u.id = h.assignee_user_id", "h.status <> 'CANCELLED'", "h.created_at::date", null, null, null,
                    time("h.created_at::date", d("tur", "Konu türü", "(select name from definition where id = h.type_id)"), d("durum", "Durum", "case h.status when 'OPEN' then 'Bizde bekliyor' when 'WAITING' then 'Müşteri bekleniyor' else 'Çözüldü' end"),
                            d("atanan", "İlgilenen", "u.full_name"), d("musteri", "Müşteri", "coalesce(c.title, h.contact_name)"), d("nereden", "Nereden geldi", "case when h.from_form then 'Form' else 'Ofis' end")),
                    List.of(m("adet", "Talep sayısı", "count(*)", false), m("ilk", "İlk cevap süresi (saat)", "avg(extract(epoch from (h.first_reply_at - h.created_at)) / 3600) filter (where h.first_reply_at is not null)", false))),
            new Source("uretim", "Üretim", Modules.URETIM, Access.URETIM, null, "production_order o join product p on p.id = o.product_id", "o.status = 'DONE'", "o.done_on", "o.branch_id", null, null,
                    time("o.done_on", d("urun", "Ürün", "p.name"), d("urun_turu", "Ürün türü", "(select name from definition where id = p.type_id)"), d("acan", "Açan", "o.created_by")),
                    List.of(m("miktar", "Üretilen miktar", "sum(o.done_qty)", false), m("adet", "Emir sayısı", "count(*)", false), new Measure("maliyet", "Toplam maliyet", "sum(o.done_qty * o.unit_cost)", true, "stok.maliyet"))));

    private final JdbcClient jdbc;
    private final Modules modules;
    private final Access access;
    private final CurrentUser currentUser;

    public record Option(String key, String name) {}
    public record MeasureInfo(String key, String name, boolean money) {}
    public record SourceInfo(String key, String name, boolean dated, List<Option> dims, List<MeasureInfo> measures) {}
    public record Query(@NotBlank String source, @NotBlank String rows, String cols, @NotBlank String measure, LocalDate from, LocalDate to, Map<String, String> filters) {}
    public record Result(List<String> rows, List<String> cols, List<List<BigDecimal>> cells, List<BigDecimal> rowTotals, List<BigDecimal> colTotals, BigDecimal total, boolean money, boolean truncated, String rowName, String colName, String measureName) {}
    public record Saved(Long id, String name, boolean shared, boolean mine, String owner, String spec, Instant createdAt) {}
    public record SaveInput(@NotBlank @Size(max = 120) String name, boolean shared, @NotBlank @Size(max = 4000) String spec) {}

    private boolean sees(Source s) {
        return (s.module() == null || modules.has(s.module())) && access.can(s.area()) && (s.perm() == null || access.has(s.perm()));
    }

    private Source source(String key) {
        Source s = SOURCES.stream().filter(x -> x.key().equals(key)).findFirst().orElseThrow(() -> ApiException.notFound("Rapor kaynağı"));
        if (!sees(s)) throw ApiException.forbidden();
        return s;
    }

    /** Kaynağın boyutları: katalogdakiler ve kaynağın kaydına bağlı tanımlı alanlar (sayı ve tarih alanları boyut olmaz). */
    private List<Dim> dims(Source s) {
        List<Dim> out = new ArrayList<>(s.dims());
        if (s.extraEntity() != null)
            jdbc.sql("select id, name from custom_field where entity = :e and active and kind in ('CHOICE','TEXT','CHECK') order by sort, id").param("e", s.extraEntity())
                    .query((rs, n) -> new Dim("ek" + rs.getLong(1), rs.getString(2), "(select case cv.value when 'true' then 'Evet' when 'false' then 'Hayır' else cv.value end from custom_value cv where cv.field_id = " + rs.getLong(1) + " and cv.entity_id = " + s.extraId() + ")"))
                    .list().forEach(out::add);
        return out;
    }

    private List<Measure> measures(Source s) {
        return s.measures().stream().filter(m -> m.perm() == null || access.has(m.perm())).toList();
    }

    @GetMapping("/sources")
    @Transactional(readOnly = true)
    List<SourceInfo> sources() {
        return SOURCES.stream().filter(this::sees).map(s -> new SourceInfo(s.key(), s.name(), s.date() != null, dims(s).stream().map(d -> new Option(d.key(), d.name())).toList(),
                measures(s).stream().map(m -> new MeasureInfo(m.key(), m.name(), m.money())).toList())).toList();
    }

    private static <T> T pick(List<T> all, java.util.function.Function<T, String> key, String wanted, String what) {
        return all.stream().filter(x -> key.apply(x).equals(wanted)).findFirst().orElseThrow(() -> ApiException.rule(what + " bu kaynakta yok"));
    }

    private record Where(String sql, Map<String, Object> params) {}

    private Where where(Source s, List<Dim> dims, Query q) {
        List<String> parts = new ArrayList<>();
        Map<String, Object> params = new LinkedHashMap<>();
        if (s.where() != null) parts.add(s.where());
        if (s.date() != null && q.from() != null) { parts.add(s.date() + " >= :from"); params.put("from", q.from()); }
        if (s.date() != null && q.to() != null) { parts.add(s.date() + " <= :to"); params.put("to", q.to()); }
        if (s.branch() != null && !BranchScope.all()) { parts.add(s.branch() + " in (:branches)"); params.put("branches", BranchScope.ids()); }
        int i = 0;
        for (var f : (q.filters() == null ? Map.<String, String>of() : q.filters()).entrySet()) {
            if (f.getValue() == null) continue;
            Dim d = pick(dims, Dim::key, f.getKey(), "Süzgeç");
            String name = "f" + i++;
            parts.add(f.getValue().isEmpty() ? "(" + d.sql() + ") is null" : "(" + d.sql() + ")::text = :" + name);
            if (!f.getValue().isEmpty()) params.put(name, f.getValue());
        }
        return new Where(parts.isEmpty() ? "" : " where " + String.join(" and ", parts), params);
    }

    /** Bir boyutun aldığı değerler (süzgeç seçenekleri), en çok görülenden başlayarak. */
    @GetMapping("/values")
    @Transactional(readOnly = true)
    List<String> values(@RequestParam String source, @RequestParam String dim) {
        Source s = source(source);
        Dim d = pick(dims(s), Dim::key, dim, "Boyut");
        Where w = where(s, List.of(), new Query(source, dim, null, "x", null, null, null));
        var spec = jdbc.sql("select (" + d.sql() + ")::text as v from " + s.from() + w.sql() + " group by 1 order by count(*) desc limit 200");
        for (var p : w.params().entrySet()) spec = spec.param(p.getKey(), p.getValue());
        return spec.query((rs, n) -> rs.getString(1) == null ? "" : rs.getString(1)).list();
    }

    @PostMapping("/run")
    @Transactional(readOnly = true)
    Result run(@Valid @RequestBody Query q) {
        Source s = source(q.source());
        List<Dim> dims = dims(s);
        Dim row = pick(dims, Dim::key, q.rows(), "Satır");
        Dim col = q.cols() == null || q.cols().isBlank() ? null : pick(dims, Dim::key, q.cols(), "Sütun");
        Measure m = pick(measures(s), Measure::key, q.measure(), "Ölçü");
        Where w = where(s, dims, q);
        String sql = "select (" + row.sql() + ")::text as r, " + (col == null ? "null::text" : "(" + col.sql() + ")::text") + " as c, " + m.sql() + " as v from " + s.from() + w.sql() + " group by 1, 2";
        var spec = jdbc.sql(sql);
        for (var p : w.params().entrySet()) spec = spec.param(p.getKey(), p.getValue());
        record Cell(String r, String c, BigDecimal v) {}
        List<Cell> cells = spec.query((rs, n) -> new Cell(rs.getString(1) == null ? "(boş)" : rs.getString(1), rs.getString(2) == null ? (col == null ? "" : "(boş)") : rs.getString(2), rs.getBigDecimal(3) == null ? BigDecimal.ZERO : rs.getBigDecimal(3))).list();
        // Ortalama gibi toplanamayan ölçülerde satır ve sütun toplamı anlamlı değildir; yine de sıralama için hücrelerin toplamı kullanılır
        boolean timeRow = List.of("ay", "yil", "ceyrek", "haftagunu").contains(row.key()), timeCol = col != null && List.of("ay", "yil", "ceyrek", "haftagunu").contains(col.key());
        Map<String, BigDecimal> rowSum = new HashMap<>(), colSum = new HashMap<>();
        for (Cell c : cells) { rowSum.merge(c.r(), c.v(), BigDecimal::add); colSum.merge(c.c(), c.v(), BigDecimal::add); }
        Comparator<String> byValueR = Comparator.comparing((String k) -> rowSum.get(k)).reversed(), byValueC = Comparator.comparing((String k) -> colSum.get(k)).reversed();
        List<String> rows = rowSum.keySet().stream().sorted(timeRow ? Comparator.naturalOrder() : byValueR).toList(), cols = colSum.keySet().stream().sorted(timeCol ? Comparator.naturalOrder() : byValueC).toList();
        boolean truncated = rows.size() > MAX_ROWS || cols.size() > MAX_COLS;
        // Zaman sütununda son dönemler, diğerlerinde en büyükler kalır
        if (rows.size() > MAX_ROWS) rows = timeRow ? rows.subList(rows.size() - MAX_ROWS, rows.size()) : rows.subList(0, MAX_ROWS);
        if (cols.size() > MAX_COLS) cols = timeCol ? cols.subList(cols.size() - MAX_COLS, cols.size()) : cols.subList(0, MAX_COLS);
        Map<String, Integer> ri = new HashMap<>(), ci = new HashMap<>();
        for (int i = 0; i < rows.size(); i++) ri.put(rows.get(i), i);
        for (int i = 0; i < cols.size(); i++) ci.put(cols.get(i), i);
        BigDecimal[][] grid = new BigDecimal[rows.size()][cols.size()];
        for (Cell c : cells) if (ri.containsKey(c.r()) && ci.containsKey(c.c())) grid[ri.get(c.r())][ci.get(c.c())] = c.v().setScale(2, RoundingMode.HALF_UP);
        List<List<BigDecimal>> out = new ArrayList<>();
        for (BigDecimal[] line : grid) out.add(Arrays.asList(line));
        List<String> shownRows = rows, shownCols = cols;
        return new Result(rows, cols, out, shownRows.stream().map(r -> rowSum.get(r).setScale(2, RoundingMode.HALF_UP)).toList(), shownCols.stream().map(c -> colSum.get(c).setScale(2, RoundingMode.HALF_UP)).toList(),
                shownRows.stream().map(rowSum::get).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP), m.money(), truncated, row.name(), col == null ? null : col.name(), m.name());
    }

    // ---- Kaydedilen raporlar

    @GetMapping("/reports")
    @Transactional(readOnly = true)
    List<Saved> reports() {
        Long me = currentUser.get().getId();
        return jdbc.sql("select r.id, r.name, r.shared, r.user_id = :me as mine, u.full_name as owner, r.spec, r.created_at from saved_report r join app_user u on u.id = r.user_id where r.user_id = :me or r.shared order by r.name").param("me", me).query(Saved.class).list();
    }

    @PostMapping("/reports")
    @Transactional
    Saved save(@Valid @RequestBody SaveInput in) {
        Long id = jdbc.sql("insert into saved_report (name, user_id, shared, spec) values (:n, :u, :s, :spec) returning id").param("n", in.name().trim()).param("u", currentUser.get().getId()).param("s", in.shared()).param("spec", in.spec()).query(Long.class).single();
        return reports().stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow();
    }

    @PutMapping("/reports/{id}")
    @Transactional
    Saved update(@PathVariable Long id, @Valid @RequestBody SaveInput in) {
        own(id);
        jdbc.sql("update saved_report set name = :n, shared = :s, spec = :spec where id = :id").param("n", in.name().trim()).param("s", in.shared()).param("spec", in.spec()).param("id", id).update();
        return reports().stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow();
    }

    @DeleteMapping("/reports/{id}")
    @Transactional
    void remove(@PathVariable Long id) {
        own(id);
        jdbc.sql("delete from saved_report where id = :id").param("id", id).update();
    }

    /** Raporu sahibi ya da yönetici değiştirir ve siler. */
    private void own(Long id) {
        Long owner = jdbc.sql("select user_id from saved_report where id = :id").param("id", id).query(Long.class).optional().orElseThrow(() -> ApiException.notFound("Rapor"));
        AppUser me = currentUser.get();
        if (!owner.equals(me.getId()) && me.getRole() != AppUser.Role.ADMIN) throw ApiException.forbidden();
    }
}
