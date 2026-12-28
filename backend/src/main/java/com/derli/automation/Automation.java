package com.derli.automation;

import com.derli.common.ApiException;
import com.derli.common.Happened;
import com.derli.customer.Balances;
import com.derli.mail.MailController;
import com.derli.settings.Modules;
import com.derli.tenant.Background;
import com.derli.work.Notifier;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Types;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Otomasyon kuralları (Odoo'daki otomatik eylemlerin sade hali): "şu olunca şunu yap". Kural = tetikleyici + koşul (gün, tutar) + eylem.
 *  - Tetikleyici iki türdür: zamana bağlı (her sabah bakılır: vadesi geçen fatura, biten sözleşme, azalan stok) ve olaya bağlı (olduğu anda: servis tamamlandı, fatura kesildi).
 *  - Eylem: uygulama içi bildirim, müşteriye e-posta, belirli adrese e-posta.
 * Katalog koddadır (TRIGGERS, ACTIONS): yeni uygulama kendi tetikleyicisini buraya sorgusuyla yazar, olayını {@link Happened} ile yayınlar; kural ekranı kendiliğinden görür.
 * Kural para, stok ve belge üretmez; yalnızca haber verir. Aynı kayıt için bir kez çalışır (istenirse N günde bir yineler); müşteriye giden e-posta
 * müşteri başına tek iletide toplanır ve bir çalışmada en çok {@link #CAP} kayıt işlenir (ilk açılışta yüzlerce ileti gitmesin diye).
 */
@Slf4j
@RestController
@RequestMapping("/api/automation")
@RequiredArgsConstructor
public class Automation {
    static final int CAP = 200;
    static final String DAILY = "zaman.hersabah";
    /** Kayda bağlı olmayan işler: yalnızca "Her sabah" tetikleyicisiyle kullanılır. Yenisi buraya ve ACTIONS'a yazılır. */
    static final java.util.Set<String> DAILY_ACTIONS = java.util.Set.of("FETCH_INCOMING", "FETCH_ORDERS", "FETCH_REVIEWS");
    private static final String OPEN_TICKET = "t.status in ('OPEN','IN_PROGRESS','WAITING_PART')";

    /**
     * sql: id, doc, customer_id, customer, email, amount, owner_id, day sütunlarını döner. Zamana bağlıda :days, olaya bağlıda :id parametresi vardır.
     * daysLabel boşsa gün sorulmaz. amountLabel doluysa "en az tutar" sorulur.
     */
    public record Trigger(String key, String module, boolean event, String name, String desc, String daysLabel, String amountLabel, String entity, String link, String sql, String sample) {}

    private static String cols(String id, String doc, String customer, String email, String amount, String owner, String day) {
        return "select %s as id, %s as doc, %s as customer_id, %s as customer, %s as email, %s as amount, %s as owner_id, %s as day ".formatted(id, doc, customer + ".id", customer + ".title", email, amount, owner, day);
    }

    public static final List<Trigger> TRIGGERS = List.of(
            new Trigger("musteri.gecikmis", null, false, "Müşterinin gecikmiş borcu var", "Vadesi geçmiş borcu olan her müşteri için çalışır", null, "Gecikmiş borç en az (₺)", "CUSTOMER", "/musteriler/",
                    "select c.id, c.title as doc, c.id as customer_id, c.title as customer, c.email, 0::numeric as amount, null::bigint as owner_id, null::date as day from customer c where c.active",
                    "Sayın {musteri},\n\nKayıtlarımıza göre vadesi geçmiş {tutar} borcunuz bulunmaktadır. Ödemenizi yaptıysanız bu iletiyi dikkate almayın.\n\n{firma}"),
            new Trigger("fatura.gecikti", Modules.SATIS, false, "Faturanın vadesi geçti", "Ödenmemiş faturanın vadesinin üstünden belirtilen gün geçince", "Vadeden kaç gün sonra?", null, "INVOICE", "/faturalar/",
                    cols("i.id", "i.no", "c", "c.email", "i.payable", "null::bigint", "i.due_date") + "from invoice i join customer c on c.id = i.customer_id where i.status = 'ISSUED' and i.due_date <= current_date - :days",
                    "{belge} numaralı faturanın vadesi {tarih} tarihinde doldu, kalan {tutar} ({musteri})"),
            new Trigger("teklif.bekliyor", Modules.SATIS, false, "Teklif cevap bekliyor", "Onaylanmamış teklif belirtilen gündür bekliyorsa", "Kaç gündür bekliyor?", null, "SALE", "/satislar/",
                    cols("s.id", "s.no", "c", "c.email", "s.total", "u.id", "s.order_date") + "from sale_order s join customer c on c.id = s.customer_id left join app_user u on u.username = s.created_by where s.status = 'QUOTE' and s.order_date <= current_date - :days",
                    "{belge} numaralı teklif {gun} gündür cevap bekliyor ({musteri}, {tutar})"),
            new Trigger("sozlesme.bitiyor", Modules.SERVIS, false, "Sözleşme bitiyor", "Sözleşmenin bitişine belirtilen gün kala", "Bitişe kaç gün kala?", null, "CONTRACT", "/sozlesmeler/",
                    cols("k.id", "concat_ws(' ', d.brand, d.model, d.serial_no)", "c", "c.email", "k.monthly_fee", "null::bigint", "k.end_on")
                            + "from contract k join device d on d.id = k.device_id join customer c on c.id = d.customer_id where k.active and k.end_on between current_date and current_date + :days",
                    "{musteri} sözleşmesi {tarih} tarihinde bitiyor ({belge})"),
            new Trigger("bakim.yaklasti", Modules.SERVIS, false, "Cihazın bakımı yaklaştı", "Periyodik bakım tarihine belirtilen gün kala", "Bakıma kaç gün kala?", null, "DEVICE", "/cihazlar/",
                    cols("d.id", "concat_ws(' ', d.brand, d.model, d.serial_no)", "c", "c.email", "null::numeric", "null::bigint", "d.next_maintenance_on")
                            + "from device d join customer c on c.id = d.customer_id where d.active and d.next_maintenance_on between current_date and current_date + :days",
                    "{musteri} cihazının bakımı {tarih} tarihinde ({belge})"),
            new Trigger("servis.bekliyor", Modules.SERVIS, false, "Servis kaydı bekliyor", "Açık servis kaydı belirtilen gündür kapanmadıysa", "Kaç gündür açık?", null, "TICKET", "/servis/",
                    cols("t.id", "t.no", "c", "c.email", "null::numeric", "t.technician_id", "t.opened_at::date") + "from ticket t join customer c on c.id = t.customer_id where " + OPEN_TICKET + " and t.opened_at <= now() - make_interval(days => :days)",
                    "{belge} numaralı servis kaydı {gun} gündür açık ({musteri})"),
            new Trigger("stok.azaldi", Modules.STOK, false, "Stok azaldı", "Ürünün stoğu uyarı sınırına indiğinde", null, null, "PRODUCT", "/stok/",
                    "select p.id, p.name as doc, null::bigint as customer_id, null::varchar as customer, null::varchar as email, p.stock_qty as amount, null::bigint as owner_id, null::date as day from product p "
                            + "where p.active and p.tracked and coalesce(p.min_stock, (select low_stock_default from app_settings limit 1)) > 0 and p.stock_qty <= coalesce(p.min_stock, (select low_stock_default from app_settings limit 1))",
                    "{belge} azaldı: stokta {miktar} kaldı"),
            new Trigger("firsat.bekliyor", Modules.FIRSAT, false, "Fırsatın tahmini kapanışı geçti", "Açık fırsatın tahmini kapanış tarihi belirtilen gün geçtiyse", "Kaç gün geçti?", null, "LEAD", "/firsatlar/",
                    "select l.id, l.no || ' ' || l.title as doc, c.id as customer_id, coalesce(c.title, l.company_name, l.contact_name) as customer, coalesce(c.email, l.email) as email, l.expected_amount as amount, l.owner_user_id as owner_id, l.expected_close as day "
                            + "from lead l left join customer c on c.id = l.customer_id where l.status = 'OPEN' and l.expected_close <= current_date - :days",
                    "{belge} fırsatının tahmini kapanışı {tarih} tarihinde geçti ({musteri})"),
            new Trigger("destek.gecikti", Modules.DESTEK, false, "Destek talebi cevap bekliyor", "Bizde bekleyen talebin cevap süresi belirtilen gün aşıldıysa", "Süre kaç gün aşıldı?", null, "HELP", "/destek/",
                    "select h.id, h.no || ' ' || h.subject as doc, c.id as customer_id, coalesce(c.title, h.contact_name) as customer, coalesce(c.email, h.email) as email, null::numeric as amount, h.assignee_user_id as owner_id, h.due_at::date as day "
                            + "from help_request h left join customer c on c.id = h.customer_id where h.status = 'OPEN' and h.due_at is not null and h.due_at <= now() - make_interval(days => :days)",
                    "{belge} talebi cevap bekliyor ({musteri})"),
            new Trigger("kiralama.gecikti", Modules.KIRALAMA, false, "Kiralanan ürün dönmedi", "Dönüş tarihi belirtilen gün geçtiği halde ürün dönmediyse", "Kaç gün geçti?", null, "RENTAL", "/kiralamalar/",
                    cols("r.id", "r.no", "c", "c.email", "r.price", "null::bigint", "r.due_day") + "from rental r join customer c on c.id = r.customer_id where r.status = 'OUT' and r.due_day <= current_date - :days",
                    "{belge} numaralı kiralamanın dönüş tarihi {tarih} tarihinde geçti ({musteri})"),
            new Trigger("abonelik.bitiyor", Modules.ABONELIK, false, "Abonelik bitiyor", "Aboneliğin bitişine belirtilen gün kala", "Bitişe kaç gün kala?", null, "SUB", "/abonelikler/",
                    cols("s.id", "s.no || ' ' || s.title", "c", "c.email", "null::numeric", "null::bigint", "s.end_day") + "from subscription s join customer c on c.id = s.customer_id where s.status = 'ACTIVE' and s.kind <> 'RENTAL' and s.end_day between current_date and current_date + :days",
                    "{belge} aboneliği {tarih} tarihinde bitiyor ({musteri})"),
            new Trigger("cek.vadesi", Modules.FINANS, false, "Çekin vadesi yaklaştı", "Portföydeki ya da bankadaki çekin vadesine belirtilen gün kala", "Vadeye kaç gün kala?", null, "CHEQUE", "/cekler/",
                    cols("q.id", "coalesce(q.serial_no, 'Çek')", "c", "c.email", "q.amount", "null::bigint", "q.due_on") + "from cheque q join customer c on c.id = q.customer_id where q.status in ('PORTFOLIO','DEPOSITED') and q.due_on between current_date and current_date + :days",
                    "{belge} numaralı çekin vadesi {tarih} ({musteri}, {tutar})"),
            new Trigger("parti.sonkullanma", Modules.STOK, false, "Partinin son kullanma tarihi yaklaştı", "Stokta kalan partinin son kullanma tarihine belirtilen gün kala (seri ve parti izleme açıksa)", "Kaç gün kala?", null, "PRODUCT", "/stok/",
                    "select p.id, p.name || ', parti ' || u.code as doc, null::bigint as customer_id, null::varchar as customer, null::varchar as email, u.left_qty as amount, null::bigint as owner_id, u.expires_on as day "
                            + "from stock_unit u join product p on p.id = u.product_id where u.left_qty > 0 and u.expires_on <= current_date + :days",
                    "{belge}: son kullanma tarihi {tarih}, stokta {miktar}"),
            // Kayda bağlı olmayan iş: her sabah bir kez çalışır (o günün tek "kaydı" günün kendisidir)
            new Trigger(DAILY, null, false, "Her sabah", "Her sabah bir kez çalışır; kayda bağlı olmayan işler içindir", null, null, "DAY", "/alislar/gelen?gun=",
                    "select (current_date - date '2000-01-01')::bigint as id, 'Her sabah' as doc, null::bigint as customer_id, null::varchar as customer, null::varchar as email, null::numeric as amount, null::bigint as owner_id, current_date as day",
                    "Gelen faturalar alındı"),
            // Olaya bağlı tetikleyiciler: olduğu anda çalışır
            new Trigger("yorum.geldi", null, true, "Google'da yeni yorum geldi", "Kendiliğinden alınan her yeni Google yorumu için (\"Google yorumlarını al\" kuralı açık olmalı)", null, null, "REVIEW", "/ayarlar/google?yorum=",
                    "select r.id, (r.stars || ' yıldız') as doc, null::bigint as customer_id, r.reviewer as customer, null::varchar as email, r.stars::numeric as amount, null::bigint as owner_id, r.created_at::date as day from google_review r where r.id = :id",
                    "Google'da yeni yorum: {musteri}, {belge}."),
            new Trigger("gelen.fatura", Modules.SATINALMA, true, "Yeni gelen fatura alındı", "Entegratörden kendiliğinden çekilen her yeni fatura için (elle alınan ya da yüklenen fatura için çalışmaz)", null, null, "INCOMING", "/alislar/gelen/",
                    "select i.id, i.no as doc, null::bigint as customer_id, i.supplier_title as customer, null::varchar as email, i.total as amount, null::bigint as owner_id, i.doc_date as day from incoming_invoice i where i.id = :id",
                    "{musteri} firmasından {belge} numaralı {tutar} tutarında fatura geldi."),
            new Trigger("servis.acildi", Modules.SERVIS, true, "Servis kaydı açıldı", "Yeni servis kaydı açıldığı anda", null, null, "TICKET", "/servis/",
                    cols("t.id", "t.no", "c", "c.email", "null::numeric", "t.technician_id", "t.opened_at::date") + "from ticket t join customer c on c.id = t.customer_id where t.id = :id",
                    "Sayın {musteri},\n\n{belge} numaralı servis kaydınız açıldı. Gelişmeleri size bildireceğiz.\n\n{firma}"),
            new Trigger("servis.tamamlandi", Modules.SERVIS, true, "Servis kaydı tamamlandı", "Servis kaydı tamamlandı durumuna geçtiği anda", null, null, "TICKET", "/servis/",
                    cols("t.id", "t.no", "c", "c.email", "null::numeric", "t.technician_id", "current_date") + "from ticket t join customer c on c.id = t.customer_id where t.id = :id",
                    "Sayın {musteri},\n\n{belge} numaralı servis kaydınız tamamlandı.\n\n{firma}"),
            new Trigger("fatura.kesildi", Modules.SATIS, true, "Fatura kesildi", "Fatura kesinleştiği anda", null, null, "INVOICE", "/faturalar/",
                    cols("i.id", "i.no", "c", "c.email", "i.payable", "null::bigint", "i.due_date") + "from invoice i join customer c on c.id = i.customer_id where i.id = :id",
                    "Sayın {musteri},\n\n{belge} numaralı, {tutar} tutarındaki faturanız kesildi. Son ödeme tarihi {tarih}.\n\n{firma}"),
            new Trigger("satis.onaylandi", Modules.SATIS, true, "Satış onaylandı", "Teklif satışa döndüğü ya da satış onaylandığı anda", null, null, "SALE", "/satislar/",
                    cols("s.id", "s.no", "c", "c.email", "s.total", "u.id", "s.order_date") + "from sale_order s join customer c on c.id = s.customer_id left join app_user u on u.username = s.created_by where s.id = :id",
                    "{belge} numaralı satış onaylandı ({musteri}, {tutar})"),
            new Trigger("teklif.cevaplandi", Modules.PORTAL, true, "Müşteri teklife cevap verdi", "Müşteri portaldan teklifi onayladığı ya da reddettiği anda", null, null, "SALE", "/satislar/",
                    cols("s.id", "s.no", "c", "c.email", "s.total", "u.id", "s.order_date") + "from sale_order s join customer c on c.id = s.customer_id left join app_user u on u.username = s.created_by where s.id = :id",
                    "{musteri} {belge} numaralı teklife cevap verdi ({tutar})"),
            new Trigger("tahsilat.girildi", null, true, "Tahsilat girildi", "Müşteriden tahsilat kaydedildiği anda", null, null, "PAYMENT", "/tahsilatlar/",
                    cols("e.id", "coalesce(e.reference, 'Tahsilat')", "c", "c.email", "e.credit", "null::bigint", "e.entry_date") + "from ledger_entry e join customer c on c.id = e.customer_id where e.id = :id",
                    "Sayın {musteri},\n\n{tarih} tarihli {tutar} tutarındaki ödemeniz alınmıştır. Teşekkür ederiz.\n\n{firma}"),
            new Trigger("firsat.kazanildi", Modules.FIRSAT, true, "Fırsat kazanıldı", "Fırsat kazanıldı olarak kapatıldığı anda", null, null, "LEAD", "/firsatlar/",
                    "select l.id, l.no || ' ' || l.title as doc, c.id as customer_id, coalesce(c.title, l.company_name, l.contact_name) as customer, coalesce(c.email, l.email) as email, l.expected_amount as amount, l.owner_user_id as owner_id, current_date as day "
                            + "from lead l left join customer c on c.id = l.customer_id where l.id = :id",
                    "{belge} fırsatı kazanıldı ({musteri}, {tutar})"),
            new Trigger("destek.acildi", Modules.DESTEK, true, "Destek talebi geldi", "Yeni destek talebi açıldığı anda (formdan gelenler dahil)", null, null, "HELP", "/destek/",
                    "select h.id, h.no || ' ' || h.subject as doc, c.id as customer_id, coalesce(c.title, h.contact_name) as customer, coalesce(c.email, h.email) as email, null::numeric as amount, h.assignee_user_id as owner_id, current_date as day "
                            + "from help_request h left join customer c on c.id = h.customer_id where h.id = :id",
                    "Yeni destek talebi: {belge} ({musteri})"));

    public record Action(String key, String name, String desc) {}
    public static final List<Action> ACTIONS = List.of(
            new Action("NOTIFY", "Bildirim gönder", "Program içinde, seçilen kişilerin bildirimlerine düşer"),
            new Action("EMAIL_CUSTOMER", "Müşteriye e-posta gönder", "Müşteri kartındaki adrese gider; aynı müşterinin kayıtları tek iletide toplanır"),
            new Action("EMAIL", "Belirli bir adrese e-posta gönder", "Örn. muhasebeciye ya da yöneticiye"),
            new Action("WEBHOOK", "Bir adrese haber ver", "Başka bir programa (internet siteniz, kendi yazılımınız) kaydın bilgisi gönderilir"),
            new Action("FETCH_INCOMING", "Gelen e-Faturaları entegratörden al", "Yeni faturalar Satınalma > Gelen faturalar'a düşer; alışa siz çevirirsiniz. Elle alınmış fatura yeniden gelmez"),
            new Action("FETCH_ORDERS", "Pazaryeri ve e-ticaret siparişlerini al", "Açık satış kanallarındaki yeni siparişler alınır; ürünleri eşleşen sipariş kendiliğinden satışa döner"),
            new Action("FETCH_REVIEWS", "Google yorumlarını al", "Google İşletme Profili'ndeki yeni yorumlar alınır (Ayarlar, Google İşletme Profili'nde hesap bağlı olmalı)"),
            new Action("ORDER", "Sipariş taslağına ekle", "Azalan ürün tedarikçisinin sipariş taslağına eklenir; siparişi siz gözden geçirip verirsiniz"));

    /** Hazır kural önerisi: formu doldurur, kendiliğinden kural açmaz. Yalnızca tetikleyicisinin uygulaması açıkken önerilir. */
    public record Sample(String name, String trigger, int days, BigDecimal minAmount, String action, String target, int repeatDays, String subject, String message) {}
    public static final List<Sample> SAMPLES = List.of(
            new Sample("Gecikmiş borcu olan müşteriye hatırlatma", "musteri.gecikmis", 0, new BigDecimal("1"), "EMAIL_CUSTOMER", null, 15, "Ödeme hatırlatması", null),
            new Sample("Vadesi 7 gün geçen faturayı haber ver", "fatura.gecikti", 7, null, "NOTIFY", "ADMINS", 0, null, null),
            new Sample("Sözleşme bitimine 30 gün kala haber ver", "sozlesme.bitiyor", 30, null, "NOTIFY", "ADMINS", 0, null, null),
            new Sample("3 gündür açık servis kaydını teknisyene hatırlat", "servis.bekliyor", 3, null, "NOTIFY", "OWNER", 3, null, null),
            new Sample("Stok azalınca haber ver", "stok.azaldi", 0, null, "NOTIFY", "ADMINS", 7, null, null),
            new Sample("Stok azalınca sipariş taslağı hazırla", "stok.azaldi", 0, null, "ORDER", null, 7, null, "{belge} azaldı: stokta {miktar} kaldı"),
            new Sample("Servis tamamlanınca müşteriye bilgi ver", "servis.tamamlandi", 0, null, "EMAIL_CUSTOMER", null, 0, "Servis kaydınız tamamlandı", null),
            new Sample("Tahsilat girilince müşteriye teşekkür et", "tahsilat.girildi", 0, null, "EMAIL_CUSTOMER", null, 0, "Ödemeniz alındı", null),
            new Sample("5 gündür bekleyen teklifi hatırlat", "teklif.bekliyor", 5, null, "NOTIFY", "OWNER", 5, null, null),
            new Sample("Gelen e-Faturaları her sabah al", DAILY, 0, null, "FETCH_INCOMING", null, 0, null, "Gelen faturalar alındı"),
            new Sample("Servis tamamlanınca Google yorumu iste", "servis.tamamlandi", 0, null, "EMAIL_CUSTOMER", null, 0, "Bizi değerlendirir misiniz?",
                    "Sayın {musteri},\n\n{belge} numaralı servis kaydınız tamamlandı. Hizmetimizden memnun kaldıysanız Google'da bir yorum bırakmanız bizim için çok değerli:\n{yorum}\n\nTeşekkür ederiz.\n{firma}"),
            new Sample("Fatura kesilince Google yorumu iste", "fatura.kesildi", 0, null, "EMAIL_CUSTOMER", null, 0, "Bizi değerlendirir misiniz?",
                    "Sayın {musteri},\n\nBizi tercih ettiğiniz için teşekkür ederiz. Deneyiminizi Google'da paylaşırsanız çok seviniriz:\n{yorum}\n\n{firma}"),
            new Sample("Google yorumlarını her sabah al", DAILY, 0, null, "FETCH_REVIEWS", null, 0, null, "Yorumlar alındı"),
            new Sample("Yeni Google yorumunu haber ver", "yorum.geldi", 0, null, "NOTIFY", "ADMINS", 0, null, null),
            new Sample("Pazaryeri siparişlerini her sabah al", DAILY, 0, null, "FETCH_ORDERS", null, 0, null, "Siparişler alındı"),
            new Sample("Yeni gelen faturayı haber ver", "gelen.fatura", 0, null, "NOTIFY", "ADMINS", 0, null, null),
            new Sample("Yeni destek talebini haber ver", "destek.acildi", 0, null, "NOTIFY", "ADMINS", 0, null, null),
            new Sample("Dönmeyen kiralık ürünü haber ver", "kiralama.gecikti", 1, null, "NOTIFY", "ADMINS", 7, null, null));

    private final JdbcClient jdbc;
    private final Modules modules;
    private final Notifier notifier;
    private final MailController mail;
    private final Balances balances;
    private final Background background;
    private final com.derli.purchase.OrderController orders;
    private final com.derli.api.Outbound outbound;
    private final com.derli.purchase.IncomingController incoming;
    private final com.derli.channel.ChannelController channels;
    private final com.derli.google.GoogleProfile google;
    private final tools.jackson.databind.ObjectMapper json;

    public record Rule(Long id, String name, String triggerKey, int days, BigDecimal minAmount, String action, String target, Long targetId, String email, String subject, String message, int repeatDays,
                       boolean active, Instant lastRun, Integer lastCount, String url, String secret) {}
    public record Input(@NotBlank @Size(max = 160) String name, @NotBlank String triggerKey, @Min(0) @Max(3650) Integer days, @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal minAmount,
                        @NotBlank String action, @Pattern(regexp = "OWNER|ROLE|USER|ADMINS") String target, Long targetId, @Email @Size(max = 200) String email, @Size(max = 200) String subject,
                        @NotBlank @Size(max = 2000) String message, @Min(0) @Max(365) Integer repeatDays, Boolean active, @Size(max = 500) String url) {}
    public record Named(Long id, String name) {}
    public record Options(List<Trigger> triggers, List<Action> actions, List<Sample> samples, List<Named> roles, List<Named> users, boolean mailReady) {}
    /** Tetikleyicinin bulduğu kayıt. */
    public record Hit(Long id, String doc, Long customerId, String customer, String email, BigDecimal amount, Long ownerId, LocalDate day) {}
    public record Preview(long total, long fresh, List<Hit> rows) {}
    public record LogRow(Long id, String entity, Long entityId, String title, String result, boolean ok, Instant createdAt) {}
    public record Ran(int done, int failed) {}

    private static Trigger trigger(String key) {
        return TRIGGERS.stream().filter(t -> t.key().equals(key)).findFirst().orElseThrow(() -> ApiException.notFound("Tetikleyici"));
    }

    private boolean open(Trigger t) {
        return t.module() == null || modules.has(t.module());
    }

    @GetMapping("/options")
    @Transactional(readOnly = true)
    Options options() {
        List<Action> actions = ACTIONS.stream().filter(a -> !(a.key().equals("ORDER") || a.key().equals("FETCH_INCOMING")) || modules.has(Modules.SATINALMA)).filter(a -> !a.key().equals("FETCH_ORDERS") || modules.has(Modules.SATIS)).toList();
        List<Trigger> triggers = TRIGGERS.stream().filter(this::open).map(t -> new Trigger(t.key(), t.module(), t.event(), t.name(), t.desc(), t.daysLabel(), t.amountLabel(), t.entity(), t.link(), null, t.sample())).toList();
        Set<String> keys = new HashSet<>(triggers.stream().map(Trigger::key).toList());
        return new Options(triggers, actions, SAMPLES.stream().filter(s -> keys.contains(s.trigger()) && actions.stream().anyMatch(a -> a.key().equals(s.action()))).toList(),
                jdbc.sql("select id, name from access_role order by name").query(Named.class).list(),
                jdbc.sql("select id, full_name as name from app_user where active order by full_name").query(Named.class).list(), mail.ready());
    }

    @GetMapping("/rules")
    @Transactional(readOnly = true)
    List<Rule> rules() {
        return jdbc.sql("select id, name, trigger_key, days, min_amount, action, target, target_id, email, subject, message, repeat_days, active, last_run, last_count, url, secret from automation_rule order by active desc, id").query(Rule.class).list();
    }

    private Rule rule(Long id) {
        return rules().stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow(() -> ApiException.notFound("Kural"));
    }

    @PostMapping("/rules")
    @Transactional
    Rule create(@Valid @RequestBody Input in) {
        check(in);
        Long id = bind(jdbc.sql("""
                insert into automation_rule (name, trigger_key, days, min_amount, action, target, target_id, email, subject, message, repeat_days, active, url, secret)
                values (:name, :trigger, :days, :min, :action, :target, :targetId, :email, :subject, :message, :repeat, :active, :url, :secret) returning id
                """), in).query(Long.class).single();
        return rule(id);
    }

    @PutMapping("/rules/{id}")
    @Transactional
    Rule update(@PathVariable Long id, @Valid @RequestBody Input in) {
        rule(id);
        check(in);
        bind(jdbc.sql("""
                update automation_rule set name = :name, trigger_key = :trigger, days = :days, min_amount = :min, action = :action, target = :target, target_id = :targetId, email = :email,
                       subject = :subject, message = :message, repeat_days = :repeat, active = :active, url = :url, secret = coalesce(secret, :secret) where id = :id
                """), in).param("id", id).update();
        return rule(id);
    }

    @DeleteMapping("/rules/{id}")
    @Transactional
    void delete(@PathVariable Long id) {
        rule(id);
        jdbc.sql("delete from automation_rule where id = :id").param("id", id).update();
    }

    private JdbcClient.StatementSpec bind(JdbcClient.StatementSpec spec, Input in) {
        boolean notify = in.action().equals("NOTIFY");
        return spec.param("name", in.name().trim()).param("trigger", in.triggerKey()).param("days", in.days() == null ? 0 : in.days()).param("min", in.minAmount(), Types.NUMERIC).param("action", in.action())
                .param("target", notify ? in.target() : null, Types.VARCHAR).param("targetId", notify ? in.targetId() : null, Types.BIGINT).param("email", in.action().equals("EMAIL") ? in.email().trim() : null, Types.VARCHAR)
                .param("subject", notify || in.subject() == null || in.subject().isBlank() ? null : in.subject().trim(), Types.VARCHAR).param("message", in.message().trim())
                .param("repeat", in.repeatDays() == null ? 0 : in.repeatDays()).param("active", in.active() == null || in.active())
                .param("url", in.action().equals("WEBHOOK") ? in.url().trim() : null, Types.VARCHAR)
                // İmza anahtarı kural ilk kez "adrese haber ver" olduğunda üretilir ve sonra değişmez
                .param("secret", in.action().equals("WEBHOOK") ? java.util.HexFormat.of().formatHex(new java.security.SecureRandom().generateSeed(24)) : null, Types.VARCHAR);
    }

    private void check(Input in) {
        Trigger t = trigger(in.triggerKey());
        if (!open(t)) throw ApiException.rule("Bu tetikleyicinin uygulaması açık değil");
        if (ACTIONS.stream().noneMatch(a -> a.key().equals(in.action()))) throw ApiException.notFound("Eylem");
        // "Her sabah" kayda bağlı değildir: yalnızca kayıt istemeyen işle kullanılır; o iş de başka tetikleyiciyle kullanılmaz
        if (t.key().equals(DAILY) != DAILY_ACTIONS.contains(in.action())) throw ApiException.rule(t.key().equals(DAILY) ? "\"Her sabah\" ile yalnızca kayda bağlı olmayan işler (gelen faturaları ya da siparişleri alma) kullanılır" : "Bu iş \"Her sabah\" ile kullanılır");
        if (in.message().contains("{yorum}") && google.reviewUrl().isBlank()) throw ApiException.rule("Yazıda {yorum} var ama yorum bağlantısı girilmemiş (Ayarlar, Google İşletme Profili)");
        switch (in.action()) {
            case "NOTIFY" -> {
                if (in.target() == null) throw ApiException.rule("Bildirimin kime gideceğini seçin");
                if ((in.target().equals("ROLE") || in.target().equals("USER")) && in.targetId() == null) throw ApiException.rule(in.target().equals("ROLE") ? "Rol seçin" : "Kişi seçin");
            }
            case "EMAIL" -> {
                if (in.email() == null || in.email().isBlank()) throw ApiException.rule("E-posta adresini yazın");
            }
            case "WEBHOOK" -> {
                if (in.url() == null || in.url().isBlank()) throw ApiException.rule("Haber verilecek adresi yazın");
                outbound.check(in.url());
            }
            case "EMAIL_CUSTOMER" -> {
                if (t.key().equals("stok.azaldi") || t.key().equals("parti.sonkullanma") || t.key().equals("gelen.fatura") || t.key().equals("yorum.geldi")) throw ApiException.rule("Bu tetikleyicide müşteri yoktur; bildirim ya da belirli adrese e-posta seçin");
            }
            case "ORDER" -> {
                if (!t.key().equals("stok.azaldi")) throw ApiException.rule("Sipariş taslağı yalnızca stok azaldığında açılır");
                if (!modules.has(Modules.SATINALMA)) throw ApiException.rule("Sipariş için Satınalma uygulaması açık olmalı");
            }
            default -> { }
        }
    }

    /** Kuralın şu an bulduğu kayıtlar: kuralı açmadan önce kaç kayda dokunacağını görmek için. */
    @GetMapping("/rules/{id}/preview")
    @Transactional(readOnly = true)
    Preview preview(@PathVariable Long id) {
        Rule r = rule(id);
        Trigger t = trigger(r.triggerKey());
        if (t.event()) return new Preview(0, 0, List.of());
        List<Hit> hits = find(r, t);
        List<Hit> fresh = hits.stream().filter(h -> !handled(r, t, h)).toList();
        return new Preview(hits.size(), fresh.size(), fresh.stream().limit(50).toList());
    }

    @GetMapping("/rules/{id}/log")
    @Transactional(readOnly = true)
    List<LogRow> log(@PathVariable Long id) {
        return jdbc.sql("select id, entity, entity_id, title, result, ok, created_at from automation_log where rule_id = :r order by id desc limit 100").param("r", id).query(LogRow.class).list();
    }

    @PostMapping("/rules/{id}/run")
    @Transactional
    public Ran runNow(@PathVariable Long id) {
        Rule r = rule(id);
        Trigger t = trigger(r.triggerKey());
        if (t.event()) throw ApiException.rule("Bu kural olay olduğu anda kendiliğinden çalışır");
        return run(r, t);
    }

    /** Her sabah: zamana bağlı etkin kurallar her firmada sırayla çalışır. */
    @Scheduled(cron = "${derli.automation-cron:0 0 9 * * *}")
    public void morning() {
        background.everywhere("Otomasyon kuralları", this::runAll);
    }

    /** Seçili firmada zamana bağlı bütün etkin kuralları çalıştırır; testler doğrudan çağırır. */
    @Transactional
    public int runAll() {
        int done = 0;
        for (Rule r : rules()) {
            if (!r.active()) continue;
            Trigger t = TRIGGERS.stream().filter(x -> x.key().equals(r.triggerKey())).findFirst().orElse(null);
            if (t == null || t.event() || !open(t)) continue;
            try {
                done += run(r, t).done();
            } catch (RuntimeException e) {
                log.warn("Otomasyon kuralı çalışmadı ({}): {}", r.name(), e.getMessage());
            }
        }
        return done;
    }

    /** Olay yayınlanınca: o tetikleyiciye bağlı etkin kurallar aynı işlemin içinde çalışır. Kuralın hatası asıl işi bozmaz. */
    @EventListener
    public void on(Happened e) {
        Trigger t = TRIGGERS.stream().filter(x -> x.event() && x.key().equals(e.key())).findFirst().orElse(null);
        if (t == null || !open(t)) return;
        List<Rule> active;
        try {
            active = jdbc.sql("select id, name, trigger_key, days, min_amount, action, target, target_id, email, subject, message, repeat_days, active, last_run, last_count, url, secret from automation_rule where active and trigger_key = :k")
                    .param("k", t.key()).query(Rule.class).list();
        } catch (RuntimeException ex) {
            return;
        }
        for (Rule r : active) {
            try {
                List<Hit> hits = jdbc.sql(t.sql()).param("id", e.id()).query(Hit.class).list();
                act(r, t, hits);
            } catch (RuntimeException ex) {
                log.warn("Otomasyon kuralı çalışmadı ({}): {}", r.name(), ex.getMessage());
            }
        }
    }

    private Ran run(Rule r, Trigger t) {
        List<Hit> fresh = find(r, t).stream().filter(h -> !handled(r, t, h)).limit(CAP).toList();
        Ran out = act(r, t, fresh);
        jdbc.sql("update automation_rule set last_run = now(), last_count = :n where id = :id").param("n", out.done()).param("id", r.id()).update();
        return out;
    }

    /** Tetikleyicinin sorgusu ve sorguyla yazılamayan koşullar: açık borç dağılımı tek hesaptan (Balances) gelir. */
    private List<Hit> find(Rule r, Trigger t) {
        List<Hit> hits = t.sql().contains(":days") ? jdbc.sql(t.sql()).param("days", r.days()).query(Hit.class).list() : jdbc.sql(t.sql()).query(Hit.class).list();
        BigDecimal min = r.minAmount() == null ? BigDecimal.ZERO : r.minAmount();
        if (t.key().equals("fatura.gecikti")) {
            Map<Long, BigDecimal> open = balances.openByInvoice();
            return hits.stream().filter(h -> open.getOrDefault(h.id(), BigDecimal.ZERO).signum() > 0).map(h -> amount(h, open.get(h.id()))).toList();
        }
        if (t.key().equals("musteri.gecikmis")) {
            Map<Long, Balances.Balance> all = balances.all();
            return hits.stream().filter(h -> all.containsKey(h.id()) && all.get(h.id()).overdue().signum() > 0 && all.get(h.id()).overdue().compareTo(min) >= 0).map(h -> amount(h, all.get(h.id()).overdue())).toList();
        }
        return hits;
    }

    private static Hit amount(Hit h, BigDecimal amount) {
        return new Hit(h.id(), h.doc(), h.customerId(), h.customer(), h.email(), amount, h.ownerId(), h.day());
    }

    /** Bu kural bu kayıt için daha önce başarıyla çalıştı mı (yineleme süresi dolmadıysa evet). */
    private boolean handled(Rule r, Trigger t, Hit h) {
        return jdbc.sql("select count(*) from automation_log where rule_id = :r and entity = :e and entity_id = :i and ok and (:rep = 0 or created_at > now() - make_interval(days => :rep))")
                .param("r", r.id()).param("e", t.entity()).param("i", h.id()).param("rep", r.repeatDays()).query(Long.class).single() > 0;
    }

    private Ran act(Rule r, Trigger t, List<Hit> hits) {
        int done = 0, failed = 0;
        if (r.action().equals("EMAIL_CUSTOMER")) {
            // Aynı müşterinin kayıtları tek iletide toplanır
            Map<String, List<Hit>> byCustomer = new LinkedHashMap<>();
            for (Hit h : hits) byCustomer.computeIfAbsent(h.customerId() != null ? "c" + h.customerId() : "x" + h.id(), k -> new ArrayList<>()).add(h);
            for (List<Hit> group : byCustomer.values()) {
                Hit first = group.get(0);
                String result;
                boolean ok = false;
                if (first.email() == null || first.email().isBlank()) result = "E-posta adresi yok, gönderilmedi";
                else {
                    ok = mail.trySend(first.email().trim(), fill(r.subject() == null ? r.name() : r.subject(), r, group), fill(r.message(), r, group));
                    result = ok ? "E-posta gönderildi: " + first.email().trim() : "E-posta gönderilemedi (Ayarlar, E-posta)";
                }
                for (Hit h : group) write(r, t, h, result, ok);
                if (ok) done += group.size(); else failed += group.size();
            }
            return new Ran(done, failed);
        }
        for (Hit h : hits) {
            String text = fill(r.message(), r, List.of(h));
            boolean ok;
            String result;
            if (r.action().equals("FETCH_INCOMING")) {
                try {
                    result = incoming.pull(true).message();
                    ok = true;
                } catch (ApiException e) {
                    result = e.getMessage();
                    ok = false;
                }
            } else if (r.action().equals("FETCH_REVIEWS")) {
                try {
                    result = google.pull(true).message();
                    ok = true;
                } catch (ApiException e) {
                    result = e.getMessage();
                    ok = false;
                }
            } else if (r.action().equals("FETCH_ORDERS")) {
                try {
                    result = channels.fetch().message();
                    ok = true;
                } catch (ApiException e) {
                    result = e.getMessage();
                    ok = false;
                }
            } else if (r.action().equals("ORDER")) {
                result = orders.draftFor(h.id());
                ok = true;
                if (result.startsWith("Sipariş taslağına"))
                    notifier.sendFromOutside(jdbc.sql("select a.id from app_user a where a.active and " + com.derli.security.Access.sqlCan("a", com.derli.security.Access.SATINALMA)).query(Long.class).list(), h.doc() + " azaldı. " + result, "/siparisler");
            } else if (r.action().equals("WEBHOOK")) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("kural", r.name());
                body.put("olay", t.key());
                body.put("kayit", t.entity());
                body.put("id", h.id());
                body.put("belge", h.doc());
                body.put("musteriId", h.customerId());
                body.put("musteri", h.customer());
                body.put("tutar", h.amount());
                body.put("tarih", h.day() == null ? null : h.day().toString());
                body.put("mesaj", text);
                body.put("gonderildi", Instant.now().toString());
                ok = outbound.post(r.url(), r.secret(), json.writeValueAsString(body));
                result = ok ? "Adrese haber verildi" : "Adrese haber verilemedi (adres cevap vermedi)";
            } else if (r.action().equals("EMAIL")) {
                ok = mail.trySend(r.email(), fill(r.subject() == null ? r.name() : r.subject(), r, List.of(h)), text);
                result = ok ? "E-posta gönderildi: " + r.email() : "E-posta gönderilemedi (Ayarlar, E-posta)";
            } else {
                List<Long> to = receivers(r, h);
                notifier.sendFromOutside(to, text, t.link() + h.id());
                ok = !to.isEmpty();
                result = ok ? to.size() + " kişiye bildirim gönderildi" : "Bildirim gidecek kimse bulunamadı";
            }
            write(r, t, h, result, ok);
            if (ok) done++; else failed++;
        }
        return new Ran(done, failed);
    }

    /** Bildirimin alıcıları. Sorumlusu olmayan kayıtta bildirim yöneticilere düşer (habersiz kalmasın). */
    private List<Long> receivers(Rule r, Hit h) {
        String admins = "select id from app_user where active and role = 'ADMIN'";
        return switch (r.target() == null ? "ADMINS" : r.target()) {
            case "OWNER" -> h.ownerId() != null ? List.of(h.ownerId()) : jdbc.sql(admins).query(Long.class).list();
            case "ROLE" -> jdbc.sql("select id from app_user where active and access_role_id = :r").param("r", r.targetId()).query(Long.class).list();
            case "USER" -> List.of(r.targetId());
            default -> jdbc.sql(admins).query(Long.class).list();
        };
    }

    private void write(Rule r, Trigger t, Hit h, String result, boolean ok) {
        jdbc.sql("insert into automation_log (rule_id, entity, entity_id, title, result, ok) values (:r, :e, :i, :t, :res, :ok)").param("r", r.id()).param("e", t.entity()).param("i", h.id())
                .param("t", cut(h.doc() == null ? "" : h.doc(), 300)).param("res", cut(result, 300)).param("ok", ok).update();
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    /** Metindeki yer tutucuları doldurur: {musteri}, {belge}, {tutar}, {miktar}, {tarih}, {gun}, {firma}. Birden çok kayıt varsa belgeler listelenir, tutar toplanır. */
    private String fill(String text, Rule r, List<Hit> hits) {
        Hit h = hits.get(0);
        DecimalFormat money = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.forLanguageTag("tr-TR")));
        BigDecimal sum = hits.stream().map(Hit::amount).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean priced = hits.stream().anyMatch(x -> x.amount() != null);
        String docs = hits.size() == 1 ? nvl(h.doc()) : String.join(", ", hits.stream().map(x -> nvl(x.doc()) + (x.amount() != null ? " (" + money.format(x.amount()) + " ₺)" : "")).toList());
        String firm = text.contains("{firma}") ? jdbc.sql("select company_name from app_settings limit 1").query(String.class).optional().orElse("") : "";
        if (text.contains("{yorum}")) text = text.replace("{yorum}", google.reviewUrl());
        return text.replace("{musteri}", nvl(h.customer())).replace("{belge}", docs).replace("{tutar}", priced ? money.format(sum) + " ₺" : "")
                .replace("{miktar}", priced ? sum.stripTrailingZeros().toPlainString() : "").replace("{tarih}", h.day() == null ? "" : DAY.format(h.day())).replace("{gun}", String.valueOf(r.days())).replace("{firma}", nvl(firm));
    }

    private static String nvl(String s) {
        return s == null ? "" : s;
    }

    private static String cut(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }
}
