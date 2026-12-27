package com.derli.finance;

import com.derli.collab.Activity;
import com.derli.common.ApiException;
import com.derli.customer.Balances;
import com.derli.customer.Customer;
import com.derli.customer.CustomerRepository;
import com.derli.customer.LedgerEntry;
import com.derli.customer.LedgerService;
import com.derli.security.CurrentUser;
import com.derli.settings.Modules;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Banka hareketlerini içe alma ve eşleştirme (Odoo'daki banka mutabakatının sade hali). Banka ekstresinin satırları yapıştırılarak içe alınır;
 * satır kendi başına para kaydı değildir. Kullanıcı her satırı eşleştirir: gelen para müşterinin tahsilatı (istenirse faturaya bağlı), giden para
 * tedarikçi ödemesi ya da düz hesap hareketi olur; kayıt normal yoldan (LedgerService, MoneyService) yazılır. Aynı ekstre iki kez içe alınırsa satır yinelenmez.
 * Program öneri sunar (tutarı aynı tek açık fatura, açıklamada adı geçen müşteri ya da tedarikçi); eşleştirmeyi insan onaylar.
 */
@RestController
@RequestMapping("/api/finance/bank")
@RequiredArgsConstructor
@Transactional
public class BankController {
    private final JdbcClient jdbc;
    private final MoneyService money;
    private final LedgerService ledger;
    private final CustomerRepository customers;
    private final Balances balances;
    private final Activity activity;
    private final CurrentUser currentUser;
    private final Modules modules;
    private final com.derli.purchase.SupplierController suppliers;

    public record RowInput(@NotNull LocalDate day, @NotNull @Digits(integer = 13, fraction = 2) BigDecimal amount, @NotBlank @Size(max = 500) String description) {}
    public record Import(@NotNull Long accountId, @NotEmpty @Size(max = 2000) List<@Valid RowInput> rows) {}
    public record Imported(int added, int skipped) {}
    /** Öneri: kind CUSTOMER ya da SUPPLIER; invoiceId doluysa tutarı aynı tek açık fatura bulundu. */
    public record Suggestion(String kind, Long id, String label, Long invoiceId, String invoiceNo) {}
    public record Line(Long id, Long accountId, LocalDate day, BigDecimal amount, String description, String status, String matchKind, String matchLabel, String matchLink, Suggestion suggestion) {}
    public record Board(List<Line> lines, long fresh, long matched, long ignored, boolean suppliers) {}
    public record Match(@NotNull @Pattern(regexp = "CUSTOMER|SUPPLIER|OTHER") String kind, Long customerId, Long invoiceId, Long supplierId, @Size(max = 300) String title) {}

    @PostMapping("/import")
    Imported load(@Valid @RequestBody Import in) {
        account(in.accountId());
        int added = 0, skipped = 0;
        Map<String, Integer> seen = new HashMap<>();
        for (RowInput r : in.rows()) {
            if (r.amount().signum() == 0) { skipped++; continue; }
            // Aynı gün, aynı tutar ve aynı açıklamalı gerçek satırlar (iki ayrı havale) sıra numarasıyla ayrışır; ekstre yeniden içe alınınca aynı sırayı alır ve yinelenmez
            String base = r.day() + "|" + r.amount().stripTrailingZeros().toPlainString() + "|" + r.description().trim().toLowerCase(Locale.ROOT);
            int n = seen.merge(base, 1, Integer::sum);
            int done = jdbc.sql("insert into bank_line (account_id, day, amount, description, hash, created_by) values (:a, :d, :m, :t, :h, :u) on conflict (account_id, hash) do nothing").param("a", in.accountId()).param("d", r.day())
                    .param("m", r.amount()).param("t", r.description().trim()).param("h", sha(base + "|" + n)).param("u", currentUser.get().getFullName()).update();
            if (done > 0) added++; else skipped++;
        }
        return new Imported(added, skipped);
    }

    private void account(Long id) {
        if (jdbc.sql("select count(*) from money_account where id = :a and active").param("a", id).query(Long.class).single() == 0) throw ApiException.notFound("Hesap");
    }

    private static String sha(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** f: yeni (varsayılan), eslesen, yoksayilan. Yeni satırlara öneri eklenir. */
    @GetMapping
    @Transactional(readOnly = true)
    Board list(@RequestParam(defaultValue = "0") long accountId, @RequestParam(defaultValue = "yeni") String f) {
        String status = f.equals("eslesen") ? "MATCHED" : f.equals("yoksayilan") ? "IGNORED" : "NEW";
        List<Line> lines = jdbc.sql("select id, account_id, day, amount, description, status, match_kind, match_label, match_link from bank_line where (:a = 0 or account_id = :a) and status = :s order by day desc, id desc limit 300")
                .param("a", accountId).param("s", status).query((rs, n) -> new Line(rs.getLong(1), rs.getLong(2), rs.getDate(3).toLocalDate(), rs.getBigDecimal(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), null)).list();
        boolean buys = modules.has(Modules.SATINALMA);
        if (status.equals("NEW") && !lines.isEmpty()) {
            Map<Long, BigDecimal> open = modules.has(Modules.SATIS) ? balances.openByInvoice() : Map.of();
            lines = lines.stream().map(l -> new Line(l.id(), l.accountId(), l.day(), l.amount(), l.description(), l.status(), null, null, null, suggest(l, open, buys))).toList();
        }
        var counts = jdbc.sql("select count(*) filter (where status = 'NEW'), count(*) filter (where status = 'MATCHED'), count(*) filter (where status = 'IGNORED') from bank_line where (:a = 0 or account_id = :a)").param("a", accountId)
                .query((rs, n) -> new long[] {rs.getLong(1), rs.getLong(2), rs.getLong(3)}).single();
        return new Board(lines, counts[0], counts[1], counts[2], buys);
    }

    private Suggestion suggest(Line l, Map<Long, BigDecimal> open, boolean buys) {
        if (l.amount().signum() > 0) {
            // Tutarı aynı tek açık fatura varsa en güçlü öneri odur
            List<Long> same = open.entrySet().stream().filter(e -> e.getValue().compareTo(l.amount()) == 0).map(Map.Entry::getKey).limit(2).toList();
            if (same.size() == 1) {
                var inv = jdbc.sql("select i.no, c.id, c.title from invoice i join customer c on c.id = i.customer_id where i.id = :i").param("i", same.get(0)).query((rs, n) -> new Object[] {rs.getString(1), rs.getLong(2), rs.getString(3)}).single();
                return new Suggestion("CUSTOMER", (Long) inv[1], (String) inv[2], same.get(0), (String) inv[0]);
            }
            return named("customer", "CUSTOMER", l.description());
        }
        return buys ? named("supplier", "SUPPLIER", l.description()) : null;
    }

    /** Açıklamada adının ilk iki kelimesi geçen tek kart (Türkçe harf ve büyük küçük harf duyarsız). Birden çok kart tutuyorsa öneri yapılmaz. */
    private Suggestion named(String table, String kind, String description) {
        var found = jdbc.sql("select id, title from " + table + " x where x.active and length(x.title) >= 5 and position(tr_norm(trim(split_part(trim(x.title), ' ', 1) || ' ' || split_part(trim(x.title), ' ', 2))) in tr_norm(:d)) > 0 limit 2")
                .param("d", description).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).list();
        return found.size() == 1 ? new Suggestion(kind, (Long) found.get(0)[0], (String) found.get(0)[1], null, null) : null;
    }

    private Line line(Long id) {
        return jdbc.sql("select id, account_id, day, amount, description, status, match_kind, match_label, match_link from bank_line where id = :id for update").param("id", id)
                .query((rs, n) -> new Line(rs.getLong(1), rs.getLong(2), rs.getDate(3).toLocalDate(), rs.getBigDecimal(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), null)).optional()
                .orElseThrow(() -> ApiException.notFound("Banka hareketi"));
    }

    /** Hesaba bağlı ödeme yönteminin adı (tahsilat ve ödeme kaydında görünür); bağlı yöntem yoksa "Banka". */
    private String method(Long account) {
        return jdbc.sql("select name from definition where kind = 'PAYMENT_METHOD' and account_id = :a and active order by sort, id limit 1").param("a", account).query(String.class).optional().orElse("Banka");
    }

    /** Satırı eşleştirir: gelen para tahsilat, giden para tedarikçi ödemesi ya da düz hesap hareketi olarak, satırın kendi tarihi ve hesabıyla yazılır. */
    @PostMapping("/{id}/match")
    Line match(@PathVariable Long id, @Valid @RequestBody Match in) {
        Line l = line(id);
        if (!l.status().equals("NEW")) throw ApiException.rule("Bu hareket zaten işlenmiş");
        BigDecimal abs = l.amount().abs();
        String label, link;
        switch (in.kind()) {
            case "CUSTOMER" -> {
                if (l.amount().signum() < 0) throw ApiException.rule("Giden para tahsilat olamaz. Müşteriye geri ödeme müşteri sayfasındaki \"Para iadesi yap\" ile girilir");
                if (in.customerId() == null) throw ApiException.rule("Müşteri seçin");
                Customer c = customers.findById(in.customerId()).orElseThrow(() -> ApiException.notFound("Müşteri"));
                String no = in.invoiceId() == null ? null : balances.documentNo(c.getId(), "INVOICE", in.invoiceId());
                Long moneyId = money.post(l.accountId(), l.day(), abs, "CUSTOMER", c.getTitle(), null);
                LedgerEntry e = ledger.payment(c, method(l.accountId()), l.day(), abs, no, l.description(), no == null ? null : "INVOICE", no == null ? null : in.invoiceId(), null, moneyId);
                activity.flow("PAYMENT", e.getId(), "Banka hareketinden tahsilat girildi" + (no == null ? "" : " (" + no + ")"));
                activity.log("CUSTOMER", c.getId(), "Tahsilat: " + abs.toPlainString() + " ₺, banka hareketinden");
                if (no != null) activity.log("INVOICE", in.invoiceId(), "Tahsilat: " + abs.toPlainString() + " ₺, banka hareketinden");
                label = "Tahsilat: " + c.getTitle() + (no == null ? "" : ", " + no);
                link = "/tahsilatlar/" + e.getId();
            }
            case "SUPPLIER" -> {
                if (!modules.has(Modules.SATINALMA)) throw ApiException.rule("Tedarikçi ödemesi için Satınalma uygulaması açık olmalı");
                if (l.amount().signum() > 0) throw ApiException.rule("Gelen para tedarikçi ödemesi olamaz");
                if (in.supplierId() == null) throw ApiException.rule("Tedarikçi seçin");
                var s = suppliers.get(in.supplierId());
                money.post(l.accountId(), l.day(), l.amount(), "SUPPLIER", s.title(), null);
                suppliers.post(s.id(), l.day(), "PAYMENT", method(l.accountId()), abs, BigDecimal.ZERO, null, l.description());
                label = "Tedarikçi ödemesi: " + s.title();
                link = "/tedarikciler/" + s.id();
            }
            default -> {
                String title = in.title() == null || in.title().isBlank() ? l.description() : in.title().trim();
                money.post(l.accountId(), l.day(), l.amount(), "MANUAL", title, null);
                label = "Hesap hareketi: " + title;
                link = "/finans";
            }
        }
        jdbc.sql("update bank_line set status = 'MATCHED', match_kind = :k, match_label = :l, match_link = :link where id = :id").param("k", in.kind()).param("l", label.length() > 300 ? label.substring(0, 300) : label).param("link", link).param("id", id).update();
        return line(id);
    }

    /** Programda zaten kaydı olan ya da kaydedilmeyecek satır: listeden kalkar, hiçbir kayıt yazılmaz. */
    @PostMapping("/{id}/ignore")
    Line ignore(@PathVariable Long id) {
        if (!line(id).status().equals("NEW")) throw ApiException.rule("Bu hareket zaten işlenmiş");
        jdbc.sql("update bank_line set status = 'IGNORED' where id = :id").param("id", id).update();
        return line(id);
    }

    @PostMapping("/{id}/restore")
    Line restore(@PathVariable Long id) {
        if (!line(id).status().equals("IGNORED")) throw ApiException.rule("Yalnızca yok sayılan hareket geri alınır");
        jdbc.sql("update bank_line set status = 'NEW' where id = :id").param("id", id).update();
        return line(id);
    }
}
