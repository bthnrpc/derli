package com.derli.staff;

import com.derli.common.ApiException;
import com.derli.plan.WorkDays;
import com.derli.security.Access;
import com.derli.security.Audit;
import com.derli.security.CurrentUser;
import com.derli.settings.Definitions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Bordro verileri: bordroyu program yapmaz (ücret, SGK primi ve vergi hesaplanmaz), mali müşavir kendi programında yapar.
 * Program müşavirin her ay sorduğu bilgiyi hazır verir: kim kaç gün çalıştı, kaç gün izinliydi (türüne göre), kaç gün gelmedi,
 * fazla çalışma saatleri, SGK gün önerisi, o ayın ek ödemeleri ve kesintileri, çalışanın ücreti ve kimlik bilgisi.
 * Saatler ve günler puantajın aynısıdır (StaffController.month); burada ikinci bir hesap yoktur.
 * Ücret ve kimlik bilgisi yalnızca "Ücretleri ve bordro verilerini görür" izni olana açıktır.
 */
@RestController
@RequestMapping("/api/staff/payroll")
@RequiredArgsConstructor
@Transactional
public class PayrollController {
    private static final DateTimeFormatter TR = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final String[] WEEKDAYS = {"Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi", "Pazar"};

    private final JdbcClient jdbc;
    private final StaffController staff;
    private final Access access;
    private final CurrentUser currentUser;
    private final Definitions definitions;
    private final Audit audit;

    /** leaveDays: izin türünün adı → o aydaki gün. warnings: müşavire gitmeden önce düzeltilmesi iyi olan eksikler. */
    public record Row(Long personId, String name, String identityNo, String sgkNo, String iban, String title, String department, LocalDate startedOn, LocalDate leftOn, BigDecimal salary, String salaryKind, String payrollNote,
                      int sgkDays, int absentDays, double unpaidDays, Map<String, Double> leaveDays, double normal, double extra, double overtime, double restDay, double holiday, String settled,
                      BigDecimal earn, BigDecimal cut, List<String> warnings) {}
    public record Item(Long id, Long personId, String personName, Long typeId, String typeName, String behavior, BigDecimal amount, String note, String createdBy) {}
    public record LeaveRow(Long personId, String personName, String typeName, String behavior, LocalDate fromDay, LocalDate toDay, boolean halfDay, double days) {}
    public record Data(String month, int workDays, double workHours, List<String> leaveTypes, List<Row> rows, List<Item> items, List<LeaveRow> leaves, int warnings) {}
    public record ItemInput(@NotNull Long personId, @NotBlank String month, @NotNull Long typeId, @NotNull @Positive @Digits(integer = 12, fraction = 2) BigDecimal amount, @Size(max = 300) String note) {}
    public record CardInput(@Pattern(regexp = "^$|^[0-9]{11}$", message = "Kimlik numarası 11 rakam olmalı") String identityNo, @Size(max = 30) String sgkNo, @Size(max = 34) String iban,
                            @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal salary, @Pattern(regexp = "NET|GROSS") String salaryKind, @Size(max = 300) String payrollNote) {}

    private void guard() {
        access.require("ik.hepsi");
        access.require("ik.bordro");
    }

    @GetMapping("/{month}")
    @Transactional(readOnly = true)
    public Data data(@PathVariable String month) {
        guard();
        YearMonth m = parse(month);
        StaffController.Month sheet = staff.month(month, 0);
        WorkDays cal = new WorkDays(sheet.rules().calendar());
        List<LeaveRow> leaves = leaves(m, cal);
        List<Item> items = items(m);
        Map<Long, Object[]> cards = new HashMap<>();
        jdbc.sql("select p.id, p.national_id, p.sgk_no, p.iban, p.salary, p.salary_kind, p.payroll_note, d.name from person p left join department d on d.id = p.department_id")
                .query((rs, n) -> cards.put(rs.getLong(1), new Object[] {rs.getString(2), rs.getString(3), rs.getString(4), rs.getBigDecimal(5), rs.getString(6), rs.getString(7), rs.getString(8)})).list();
        List<String> types = leaves.stream().map(LeaveRow::typeName).distinct().sorted().toList();
        List<Row> rows = new ArrayList<>();
        int warned = 0;
        for (StaffController.Sheet s : sheet.people()) {
            Long id = s.person().id();
            Object[] c = cards.getOrDefault(id, new Object[7]);
            Map<String, Double> byType = new LinkedHashMap<>();
            double unpaid = 0;
            for (LeaveRow l : leaves) {
                if (!l.personId().equals(id)) continue;
                byType.merge(l.typeName(), l.days(), Double::sum);
                if ("UNPAID".equals(l.behavior())) unpaid += l.days();
            }
            BigDecimal earn = BigDecimal.ZERO, cut = BigDecimal.ZERO;
            for (Item i : items) {
                if (!i.personId().equals(id)) continue;
                if ("CUT".equals(i.behavior())) cut = cut.add(i.amount());
                else earn = earn.add(i.amount());
            }
            var t = s.totals();
            List<String> warn = new ArrayList<>();
            long open = s.days().stream().filter(TimesheetCalculator.Day::open).count();
            if (open > 0) warn.add(open + " günün çıkışı yapılmamış");
            boolean hasOvertime = t.extra() + t.overtime() + t.restDay() + t.holiday() > 0;
            if (hasOvertime && s.settled() == null) warn.add("Fazla mesainin karşılığı (ücret ya da izin) seçilmedi; ay kapatılmamış");
            if (c[0] == null) warn.add("Kimlik numarası yazılmamış");
            if (c[3] == null) warn.add("Ücret yazılmamış");
            warned += warn.isEmpty() ? 0 : 1;
            rows.add(new Row(id, s.person().name(), (String) c[0], (String) c[1], (String) c[2], s.person().title(), (String) c[6], s.person().startedOn(), s.person().leftOn(), (BigDecimal) c[3], (String) c[4], (String) c[5],
                    s.sgkDays(), t.absentDays(), unpaid, byType, t.normal(), t.extra(), t.overtime(), t.restDay(), t.holiday(), s.settled() == null ? null : s.settled().mode(), earn, cut, warn));
        }
        return new Data(m.toString(), sheet.workDays(), sheet.workHours(), types, rows, items, leaves, warned);
    }

    /** Ayın içine düşen onaylı izinler; gün sayısı İş Kanunu'ndaki gibi sayılır (pazar ve resmî tatil izinden sayılmaz), yalnızca o aya düşen kısmı. */
    private List<LeaveRow> leaves(YearMonth m, WorkDays cal) {
        LocalDate first = m.atDay(1), last = m.atEndOfMonth();
        return jdbc.sql("""
                select l.person_id, p.name, d.name, d.behavior, l.from_day, l.to_day, l.half_day from leave_request l join person p on p.id = l.person_id join definition d on d.id = l.type_id
                where l.status = 'APPROVED' and l.from_day <= :t and l.to_day >= :f order by tr_norm(p.name), l.from_day
                """).param("f", first).param("t", last).query((rs, n) -> {
            LocalDate from = rs.getObject(5, LocalDate.class), to = rs.getObject(6, LocalDate.class);
            boolean half = rs.getBoolean(7);
            double days = half ? 0.5 : cal.leaveDays(from.isBefore(first) ? first : from, to.isAfter(last) ? last : to);
            return new LeaveRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), from, to, half, days);
        }).list();
    }

    private List<Item> items(YearMonth m) {
        return jdbc.sql("""
                select i.id, i.person_id, p.name as person_name, i.type_id, d.name as type_name, d.behavior, i.amount, i.note, i.created_by from payroll_item i join person p on p.id = i.person_id join definition d on d.id = i.type_id
                where i.month = :m order by tr_norm(p.name), i.id
                """).param("m", m.toString()).query(Item.class).list();
    }

    /** O ay için ek ödeme (prim, yardım) ya da kesinti (avans, ceza). Program bunu bir hesaba yazmaz; müşavire giden dosyada yer alır. */
    @PostMapping("/items")
    Data add(@Valid @RequestBody ItemInput in) {
        guard();
        YearMonth m = parse(in.month());
        if (jdbc.sql("select count(*) from person where id = :p").param("p", in.personId()).query(Long.class).single() == 0) throw ApiException.notFound("Çalışan");
        definitions.require(Definitions.Kind.PAY_ITEM, in.typeId(), "Ek ödeme ya da kesinti türü");
        jdbc.sql("insert into payroll_item (person_id, month, type_id, amount, note, created_by) values (:p, :m, :t, :a, :n, :by)").param("p", in.personId()).param("m", m.toString()).param("t", in.typeId())
                .param("a", in.amount()).param("n", in.note() == null || in.note().isBlank() ? null : in.note().trim(), Types.VARCHAR).param("by", currentUser.get().getFullName()).update();
        return data(m.toString());
    }

    @DeleteMapping("/items/{id}")
    void remove(@PathVariable Long id) {
        guard();
        if (jdbc.sql("delete from payroll_item where id = :id").param("id", id).update() == 0) throw ApiException.notFound("Kayıt");
    }

    public record Card(Long personId, String name, String identityNo, String sgkNo, String iban, BigDecimal salary, String salaryKind, String payrollNote) {}

    @GetMapping("/person/{id}")
    @Transactional(readOnly = true)
    public Card card(@PathVariable Long id) {
        guard();
        return jdbc.sql("select id as person_id, name, national_id as identity_no, sgk_no, iban, salary, salary_kind, payroll_note from person where id = :id").param("id", id).query(Card.class).optional().orElseThrow(() -> ApiException.notFound("Çalışan"));
    }

    /** Çalışanın bordroya giden sabit bilgisi: kimlik numarası, SGK sicil, IBAN, ücret (net ya da brüt). Çalışan formundan ayrıdır; ücret izni olmayan görmez. */
    @PutMapping("/person/{id}")
    Card saveCard(@PathVariable Long id, @Valid @RequestBody CardInput in) {
        guard();
        if (in.salary() != null && in.salaryKind() == null) throw ApiException.rule("Ücretin net mi brüt mü olduğunu seçin");
        if (jdbc.sql("update person set national_id = :t, sgk_no = :s, iban = :i, salary = :w, salary_kind = :k, payroll_note = :n where id = :id").param("t", blank(in.identityNo()), Types.VARCHAR).param("s", blank(in.sgkNo()), Types.VARCHAR)
                .param("i", in.iban() == null || in.iban().isBlank() ? null : in.iban().replace(" ", "").toUpperCase(Locale.ROOT), Types.VARCHAR).param("w", in.salary(), Types.NUMERIC)
                .param("k", in.salary() == null ? null : in.salaryKind(), Types.VARCHAR).param("n", blank(in.payrollNote()), Types.VARCHAR).param("id", id).update() == 0) throw ApiException.notFound("Çalışan");
        audit.log("Bordro bilgisi", "Çalışanın ücret ve kimlik bilgisi değişti: " + card(id).name());
        return card(id);
    }

    /** Mali müşavire verilecek dosya: Excel'de açılan dört liste ve okuma notu, tek arşivde. */
    @GetMapping("/{month}/file")
    public ResponseEntity<byte[]> file(@PathVariable String month) throws java.io.IOException {
        Data d = data(month);
        YearMonth m = parse(month);
        StaffController.Month sheet = staff.month(month, 0);
        Map<String, byte[]> files = new LinkedHashMap<>();
        List<String> head = new ArrayList<>(List.of("Ad soyad", "Kimlik no", "SGK sicil no", "Bölüm", "Görev", "İşe giriş", "İşten çıkış", "Ücret", "Ücret türü", "IBAN", "SGK günü (öneri)", "Gelmediği gün", "Ücretsiz izin (gün)"));
        d.leaveTypes().forEach(t -> head.add(t + " (gün)"));
        head.addAll(List.of("Normal çalışma (saat)", "Fazla sürelerle çalışma (saat)", "Fazla çalışma (saat)", "Hafta tatilinde çalışma (saat)", "Resmî tatilde çalışma (saat)", "Fazla mesainin karşılığı", "Ek ödemeler", "Kesintiler", "Not", "Eksikler"));
        List<List<Object>> rows = new ArrayList<>();
        for (Row r : d.rows()) {
            List<Object> x = new ArrayList<>(Arrays.asList(r.name(), r.identityNo(), r.sgkNo(), r.department(), r.title(), r.startedOn(), r.leftOn(), r.salary(), r.salaryKind() == null ? null : r.salaryKind().equals("NET") ? "Net" : "Brüt",
                    r.iban(), r.sgkDays(), r.absentDays(), r.unpaidDays()));
            d.leaveTypes().forEach(t -> x.add(r.leaveDays().getOrDefault(t, 0.0)));
            x.addAll(Arrays.asList(r.normal(), r.extra(), r.overtime(), r.restDay(), r.holiday(), r.settled() == null ? "Seçilmedi" : r.settled().equals("PAY") ? "Ücret" : "İzin", r.earn(), r.cut(), r.payrollNote(), String.join("; ", r.warnings())));
            rows.add(x);
        }
        files.put("1-bordro-ozeti.csv", csv(head, rows));
        files.put("2-izinler.csv", csv(List.of("Ad soyad", "İzin türü", "İlk gün", "Son gün", "Yarım gün", "Bu aydaki gün"),
                d.leaves().stream().map(l -> Arrays.<Object>asList(l.personName(), l.typeName(), l.fromDay(), l.toDay(), l.halfDay() ? "Evet" : "", l.days())).toList()));
        files.put("3-ek-odeme-ve-kesintiler.csv", csv(List.of("Ad soyad", "Tür", "Ek ödeme mi kesinti mi", "Tutar", "Açıklama", "Giren"),
                d.items().stream().map(i -> Arrays.<Object>asList(i.personName(), i.typeName(), "CUT".equals(i.behavior()) ? "Kesinti" : "Ek ödeme", i.amount(), i.note(), i.createdBy())).toList()));
        List<List<Object>> daily = new ArrayList<>();
        for (StaffController.Sheet s : sheet.people())
            for (TimesheetCalculator.Day x : s.days())
                daily.add(Arrays.asList(s.person().name(), x.date(), WEEKDAYS[x.date().getDayOfWeek().getValue() - 1], x.expected(), x.worked(), x.leave() == null ? "" : x.leave() + (x.leavePart() < 1 ? " (yarım gün)" : ""),
                        x.holidayPart() >= 1 ? "Resmî tatil" : x.holidayPart() > 0 ? "Yarım gün tatil" : "", x.open() ? "Çıkış yapılmamış" : x.date().getDayOfWeek() == DayOfWeek.SUNDAY && x.worked() > 0 ? "Hafta tatilinde çalışma" : ""));
        files.put("4-gunluk-puantaj.csv", csv(List.of("Ad soyad", "Tarih", "Gün", "Beklenen (saat)", "Çalışılan (saat)", "İzin", "Tatil", "Not"), daily));
        String company = jdbc.sql("select company_name from app_settings").query(String.class).optional().orElse("");
        files.put("OKUBENI.txt", ("""
                Derlip bordro verileri
                Dönem: %s
                Firma: %s
                Ayın iş günü: %d, normal çalışma saati: %s

                Bu dosyalar bordro değildir; bordroyu hazırlayan mali müşavire gereken bilgidir. Ücret, SGK primi ve vergi hesaplanmamıştır.
                Dosyalar Excel ile açılır (noktalı virgülle ayrılmış, Türkçe harfler korunur).

                1-bordro-ozeti: çalışan başına bir satır. "SGK günü" programın önerisidir: eksiksiz ay 30 gün sayılır; ücretsiz izin, gelmediği gün ve
                  ay içinde giriş ya da çıkış varsa ayın takvim gününden düşülür. Rapor gibi özel durumları ve eksik gün nedenini mali müşavir değerlendirir.
                  Saatler dört ayrı sütundadır ve aynı saat iki sütuna birden yazılmaz: fazla sürelerle çalışma (sözleşme süresi ile haftalık yasal sınır arası),
                  fazla çalışma (yasal sınırın üstü), hafta tatilinde çalışma, resmî tatilde çalışma. Katsayı uygulanmamıştır.
                  "Fazla mesainin karşılığı" firmanın o ay için seçtiğidir: Ücret (bordroya girer) ya da İzin (serbest zaman olarak kullanılır, bordroya girmez).
                2-izinler: ayın içine düşen onaylı izinler. Gün sayısında pazar ve resmî tatil sayılmaz.
                3-ek-odeme-ve-kesintiler: firmanın o ay için yazdığı prim, yardım, avans ve kesintiler.
                4-gunluk-puantaj: gün gün beklenen ve çalışılan saat.
                """).formatted(m, company, d.workDays(), String.valueOf(d.workHours()).replace('.', ',')).replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (var f : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(f.getKey()));
                zip.write(f.getValue());
                zip.closeEntry();
            }
        }
        audit.log("Dışa aktarım", "Bordro verileri indirildi: " + m);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("bordro-verileri-%s.zip".formatted(m)).build().toString()).body(out.toByteArray());
    }

    private static byte[] csv(List<String> head, List<? extends List<?>> rows) {
        StringBuilder s = new StringBuilder("\uFEFF");
        s.append(String.join(";", head)).append("\r\n");
        for (List<?> r : rows) {
            StringJoiner j = new StringJoiner(";");
            for (Object v : r) j.add(cell(v));
            s.append(j).append("\r\n");
        }
        return s.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String cell(Object v) {
        if (v == null) return "";
        if (v instanceof BigDecimal d) return d.stripTrailingZeros().toPlainString().replace('.', ',');
        if (v instanceof Double d) return BigDecimal.valueOf(d).stripTrailingZeros().toPlainString().replace('.', ',');
        if (v instanceof Number) return v.toString();
        if (v instanceof LocalDate d) return d.format(TR);
        String t = v.toString();
        // = + - @ ile başlayan metni Excel formül sanmasın
        if (t.matches("(?s)^[=+\\-@\\t].*")) t = "'" + t;
        return "\"" + t.replace("\"", "\"\"") + "\"";
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static YearMonth parse(String month) {
        try {
            return YearMonth.parse(month);
        } catch (DateTimeException e) {
            throw ApiException.rule("Ay YYYY-AA biçiminde olmalı");
        }
    }
}
