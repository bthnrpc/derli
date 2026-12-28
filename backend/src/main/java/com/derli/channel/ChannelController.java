package com.derli.channel;

import com.derli.api.Outbound;
import com.derli.common.ApiException;
import com.derli.common.Vault;
import com.derli.customer.Customer;
import com.derli.customer.CustomerRepository;
import com.derli.sale.SaleService;
import com.derli.settings.Modules;
import com.derli.tenant.Tenants;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Satış kanalları: pazaryeri ve e-ticaret sitesinden sipariş alma (Trendyol, Hepsiburada, N11, Amazon, idefix, WooCommerce, ikas, Shopify). Kanal para, stok ve cari tutmaz: sipariş satışa çevrilir, gerisini SaleService yapar.
 * Yeni siparişin bütün kalemleri bizim ürünlerimizle eşleşiyorsa satış kendiliğinden açılır; eşleşmeyen sipariş bekler, kullanıcı ürünü bir kez seçer, sonrası hatırlanır.
 * Aynı sipariş ikinci kez alınmaz (kanal + sipariş kimliği tekildir). Kanaldaki sonradan iptal buraya yansımaz; satış elle iptal edilir.
 */
@Slf4j
@RestController
@RequestMapping("/api/channels")
public class ChannelController {
    /** site: adres istenir. sellerLabel: satıcı numarası (ya da pazar yeri kodu) istenir. keyed: gizli anahtarın yanında ayrı bir anahtar istenir. tokenLabel: üçüncü bir gizli değer istenir. */
    public record Kind(String key, String name, boolean site, String sellerLabel, boolean keyed, String keyLabel, String secretLabel, String tokenLabel, String hint) {}
    public static final List<Kind> KINDS = List.of(
            new Kind("trendyol", "Trendyol", false, "Satıcı numarası", true, "API anahtarı", "API gizli anahtarı", null, "Trendyol satıcı panelinde Hesap Bilgilerim > Entegrasyon Bilgileri'nde yazar."),
            new Kind("hepsiburada", "Hepsiburada", false, "Satıcı numarası (Merchant ID)", true, "Entegrasyon kullanıcı adı", "Şifre", null, "Satıcı numarası, kullanıcı adı ve şifreyi Hepsiburada satıcı panelindeki entegrasyon bilgilerinden ya da satıcı destekten alırsınız."),
            new Kind("n11", "N11", false, null, true, "Uygulama anahtarı (appKey)", "Uygulama şifresi (appSecret)", null, "N11 mağaza panelinde Hesabım > API Hesapları'ndan alınır."),
            new Kind("amazon", "Amazon", false, "Pazar yeri kodu (Türkiye: A33AVAJ2PDY3EV)", true, "Uygulama kimliği (LWA client id)", "Uygulama şifresi (LWA client secret)", "Yenileme anahtarı (refresh token)",
                    "Seller Central'da Uygulamalar ve Hizmetler > Uygulama Geliştir'den kendi hesabınız için özel bir uygulama açın, \"Uygulamayı yetkilendir\" ile yenileme anahtarını üretin. Sipariş okuma rolü gerekir."),
            new Kind("idefix", "idefix", false, "Satıcı numarası (Vendor ID)", true, "API anahtarı", "API gizli anahtarı", null, "idefix satıcı panelinde Hesap Bilgilerim > Entegrasyon Bilgileri > Yeni API Oluştur; anahtarlar e-postayla gelir."),
            new Kind("woocommerce", "WooCommerce (kendi siteniz)", true, null, true, "Tüketici anahtarı (ck_...)", "Tüketici gizli anahtarı (cs_...)", null, "Sitenizin yönetim panelinde WooCommerce > Ayarlar > Gelişmiş > REST API'den \"Okuma\" yetkili anahtar üretin."),
            new Kind("ikas", "ikas", true, null, true, "Uygulama kimliği (client id)", "Uygulama şifresi (client secret)", null, "Adres olarak mağazanızın ikas adresini yazın (https://magazaniz.myikas.com). Anahtarı ikas panelinde Uygulamalar > Özel uygulama oluşturarak alırsınız; sipariş okuma yetkisi verin."),
            new Kind("shopify", "Shopify", true, null, false, "", "Erişim anahtarı (shpat_...)", null, "Adres olarak mağazanızın Shopify adresini yazın (https://magazaniz.myshopify.com). Anahtarı Shopify yönetiminde Ayarlar > Uygulamalar > Uygulama geliştir'den, sipariş okuma (read_orders) yetkisiyle alırsınız."));
    /** Bağlantısı henüz yazılamayanlar. Ticimax: belgesinde alan adları var, servis sözleşmesi (ad alanları) yok; bir mağazanın servis adresiyle yazılır. IdeaSoft: belgesi okunamadı. Pazarama: belgesi satıcı girişinin arkasında, açık değil. */
    public static final List<String> PLANNED = List.of("Pazarama", "Ticimax", "IdeaSoft");

    public record Channel(Long id, String kind, String kindName, String name, String sellerId, String apiKey, boolean hasSecret, String url, String customerMode, Long customerId, boolean moveStock, boolean active,
                          Instant lastSync, String lastMessage) {}
    public record Listing(List<Channel> channels, List<Kind> kinds, List<String> planned) {}
    public record Input(@NotBlank String kind, @NotBlank @Size(max = 120) String name, @Size(max = 60) String sellerId, @Size(max = 200) String apiKey, @Size(max = 300) String secret, @Size(max = 300) String url,
                        @Size(max = 2000) String token, @Pattern(regexp = "ONE|EACH") String customerMode, Boolean moveStock, Boolean active) {}
    public record Row(Long id, Long channelId, String channelName, String orderNo, LocalDate orderDate, String buyer, BigDecimal total, String status, Long saleId, String saleNo) {}
    public record Line(String code, String name, BigDecimal qty, BigDecimal price, int vatRate, Long productId, String productName) {}
    public record Detail(Row order, String email, String phone, String taxNo, String address, List<Line> lines) {}
    public record Mapping(@Size(max = 120) String code, Long productId) {}
    public record SaleInput(@Size(max = 300) List<@Valid Mapping> lines) {}
    public record Fetched(int added, int known, int sold, String message) {}
    public record Tested(boolean ok, String message) {}
    private record Saved(Long id, String kind, String name, String sellerId, String apiKey, byte[] secret, String url, String customerMode, Long customerId, boolean moveStock, boolean active, byte[] token) {}
    /** Kanaldan okunan sipariş, kanaldan bağımsız ortak biçimde. price: KDV dahil birim fiyat. vatRate boşsa ürünün oranı kullanılır. */
    record Order(String remoteId, String no, LocalDate date, String buyer, String email, String phone, String taxNo, String address, String city, BigDecimal total, List<Item> lines) {}
    record Item(String code, String barcode, String name, BigDecimal qty, BigDecimal price, Integer vatRate) {}

    private final JdbcClient jdbc;
    private final Vault vault;
    private final Outbound outbound;
    private final Tenants tenants;
    private final SaleService sales;
    private final CustomerRepository customers;
    private final Modules modules;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    ChannelController(JdbcClient jdbc, Vault vault, Outbound outbound, Tenants tenants, SaleService sales, CustomerRepository customers, Modules modules, ObjectMapper json, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.vault = vault;
        this.outbound = outbound;
        this.tenants = tenants;
        this.sales = sales;
        this.customers = customers;
        this.modules = modules;
        this.json = json;
        this.tx = tx;
    }

    // ---- Bağlantılar (yalnız yönetici değiştirir; gizli anahtar şifreli saklanır ve hiçbir cevapta dönmez)

    private static final String CHANNEL = "select id, kind, name, seller_id, api_key, secret, url, customer_mode, customer_id, move_stock, active, token from sales_channel";

    private static Kind kind(String key) {
        return KINDS.stream().filter(k -> k.key().equals(key)).findFirst().orElseThrow(() -> ApiException.rule("Bu kanal tanınmıyor"));
    }

    @GetMapping
    Listing list() {
        List<Channel> out = jdbc.sql("select id, kind, name, seller_id, api_key, secret is not null as has_secret, url, customer_mode, customer_id, move_stock, active, last_sync, last_message from sales_channel order by id")
                .query((rs, n) -> new Channel(rs.getLong(1), rs.getString(2), kind(rs.getString(2)).name(), rs.getString(3), rs.getString(4), mask(rs.getString(5)), rs.getBoolean(6), rs.getString(7), rs.getString(8),
                        rs.getObject(9, Long.class), rs.getBoolean(10), rs.getBoolean(11), rs.getTimestamp(12) == null ? null : rs.getTimestamp(12).toInstant(), rs.getString(13))).list();
        return new Listing(out, KINDS, PLANNED);
    }

    private static String mask(String key) {
        return key == null ? null : key.length() <= 6 ? "••••" : key.substring(0, 4) + "••••";
    }

    @PostMapping("/connections")
    Listing create(@Valid @RequestBody Input in) {
        check(in, null);
        if (in.secret() == null || in.secret().isBlank() || kind(in.kind()).keyed() && (in.apiKey() == null || in.apiKey().isBlank())) throw ApiException.rule("Anahtarı ve gizli anahtarı girin");
        if (kind(in.kind()).tokenLabel() != null && (in.token() == null || in.token().isBlank())) throw ApiException.rule(kind(in.kind()).tokenLabel() + " gerekli");
        jdbc.sql("insert into sales_channel (kind, name, seller_id, api_key, secret, url, customer_mode, move_stock, active, token) values (:k, :n, :s, :a, :sec, :u, :m, :st, :ac, :tok)").param("k", in.kind()).param("n", in.name().trim())
                .param("tok", in.token() == null || in.token().isBlank() ? null : vault.encrypt(in.token().trim()), java.sql.Types.BINARY)
                .param("s", nul(in.sellerId()), java.sql.Types.VARCHAR).param("a", nul(in.apiKey()), java.sql.Types.VARCHAR).param("sec", vault.encrypt(in.secret().trim())).param("u", nul(in.url()), java.sql.Types.VARCHAR)
                .param("m", in.customerMode() == null ? "ONE" : in.customerMode()).param("st", !Boolean.FALSE.equals(in.moveStock())).param("ac", !Boolean.FALSE.equals(in.active())).update();
        return list();
    }

    /** Anahtar ve gizli anahtar boş gelirse kayıtlı olana dokunulmaz. */
    @PutMapping("/connections/{id}")
    Listing update(@PathVariable Long id, @Valid @RequestBody Input in) {
        Saved old = saved(id);
        if (!old.kind().equals(in.kind())) throw ApiException.rule("Kanalın türü değiştirilemez; yeni bağlantı açın");
        check(in, old);
        jdbc.sql("update sales_channel set name = :n, seller_id = :s, url = :u, customer_mode = :m, move_stock = :st, active = :ac where id = :id").param("n", in.name().trim()).param("s", nul(in.sellerId()), java.sql.Types.VARCHAR)
                .param("u", nul(in.url()), java.sql.Types.VARCHAR).param("m", in.customerMode() == null ? old.customerMode() : in.customerMode()).param("st", !Boolean.FALSE.equals(in.moveStock()))
                .param("ac", !Boolean.FALSE.equals(in.active())).param("id", id).update();
        if (in.apiKey() != null && !in.apiKey().isBlank() && !in.apiKey().contains("•")) jdbc.sql("update sales_channel set api_key = :a where id = :id").param("a", in.apiKey().trim()).param("id", id).update();
        if (in.secret() != null && !in.secret().isBlank()) jdbc.sql("update sales_channel set secret = :s where id = :id").param("s", vault.encrypt(in.secret().trim())).param("id", id).update();
        if (in.token() != null && !in.token().isBlank()) jdbc.sql("update sales_channel set token = :s where id = :id").param("s", vault.encrypt(in.token().trim())).param("id", id).update();
        return list();
    }

    /** Bağlantıyı siler; alınmış siparişlerin kaydı da gider, açılmış satışlar durur. */
    @DeleteMapping("/connections/{id}")
    Listing delete(@PathVariable Long id) {
        saved(id);
        jdbc.sql("delete from sales_channel where id = :id").param("id", id).update();
        return list();
    }

    @PostMapping("/connections/{id}/test")
    Tested test(@PathVariable Long id) {
        try {
            int n = read(saved(id)).size();
            return new Tested(true, "Bağlantı çalışıyor; işlenmeyi bekleyen " + n + " sipariş görünüyor");
        } catch (ApiException e) {
            return new Tested(false, e.getMessage());
        }
    }

    private void check(Input in, Saved old) {
        Kind k = kind(in.kind());
        if (k.sellerLabel() != null && (in.sellerId() == null || !in.sellerId().trim().matches(k.key().equals("amazon") ? "[A-Z0-9]{8,20}" : "[0-9]{1,20}")))
            throw ApiException.rule(k.key().equals("amazon") ? "Pazar yeri kodunu yazın (Türkiye için A33AVAJ2PDY3EV)" : "Satıcı numarasını yazın (yalnızca rakam)");
        if (k.site()) {
            if (in.url() == null || in.url().isBlank()) throw ApiException.rule("Sitenizin adresini yazın");
            outbound.check(in.url(), !tenants.enabled());
        }
    }

    private Saved saved(Long id) {
        return jdbc.sql(CHANNEL + " where id = :id").param("id", id).query(Saved.class).optional().orElseThrow(() -> ApiException.notFound("Kanal"));
    }

    // ---- Sipariş alma

    /** Açık bütün kanallardan yeni siparişleri alır. Elle (düğme) ve kendiliğinden (otomasyon kuralı) aynı yoldur. */
    @PostMapping("/fetch")
    public Fetched fetch() {
        List<Saved> channels = jdbc.sql(CHANNEL + " where active order by id").query(Saved.class).list();
        if (channels.isEmpty()) throw ApiException.rule("Açık bir satış kanalı yok (Ayarlar, Satış kanalları)");
        int added = 0, known = 0, sold = 0;
        List<String> failed = new ArrayList<>();
        for (Saved c : channels) {
            String message;
            try {
                int before = added;
                for (Order o : read(c)) {
                    Long id = jdbc.sql("""
                            insert into channel_order (channel_id, remote_id, order_no, order_date, buyer, total, payload) values (:c, :r, :n, :d, :b, :t, :p)
                            on conflict (channel_id, remote_id) do nothing returning id
                            """).param("c", c.id()).param("r", cut(o.remoteId(), 80)).param("n", cut(o.no(), 80)).param("d", o.date()).param("b", cut(o.buyer().isBlank() ? "Adı yok" : o.buyer(), 200)).param("t", o.total())
                            .param("p", json.writeValueAsString(o)).query(Long.class).optional().orElse(null);
                    if (id == null) {
                        known++;
                        continue;
                    }
                    added++;
                    // Bütün kalemleri eşleşen sipariş kendiliğinden satışa döner; hata (ör. stok yetersiz) siparişi bekletir, diğerlerini durdurmaz
                    try {
                        if (Boolean.TRUE.equals(tx.execute(s -> convert(id, List.of(), false)))) sold++;
                    } catch (RuntimeException e) {
                        log.info("Kanal siparişi kendiliğinden satışa dönmedi ({}): {}", o.no(), e.getMessage());
                    }
                }
                message = (added - before) + " yeni sipariş";
            } catch (ApiException e) {
                message = e.getMessage();
                failed.add(c.name() + ": " + e.getMessage());
            }
            jdbc.sql("update sales_channel set last_sync = now(), last_message = :m where id = :id").param("m", cut(message, 300)).param("id", c.id()).update();
        }
        if (!failed.isEmpty() && added == 0 && known == 0) throw ApiException.rule(String.join("; ", failed));
        return new Fetched(added, known, sold, (added == 0 ? "Yeni sipariş yok" : added + " sipariş alındı, " + sold + " tanesi satışa döndü") + (failed.isEmpty() ? "" : ". Alınamayan: " + String.join("; ", failed)));
    }

    private static final String ROW = """
            select o.id, o.channel_id, c.name as channel_name, o.order_no, o.order_date, o.buyer, o.total, o.status, o.sale_id, (select s.no from sale_order s where s.id = o.sale_id) as sale_no
            from channel_order o join sales_channel c on c.id = o.channel_id
            """;

    @GetMapping("/orders")
    List<Row> orders(@RequestParam(defaultValue = "NEW") String status) {
        return jdbc.sql(ROW + " where o.status = :s order by o.order_date desc, o.id desc limit 300").param("s", status).query(Row.class).list();
    }

    @GetMapping("/orders/count")
    long waiting() {
        return jdbc.sql("select count(*) from channel_order where status = 'NEW'").query(Long.class).single();
    }

    @GetMapping("/orders/{id}")
    Detail order(@PathVariable Long id) {
        Row row = jdbc.sql(ROW + " where o.id = :id").param("id", id).query(Row.class).optional().orElseThrow(() -> ApiException.notFound("Sipariş"));
        Order o = payload(id);
        List<Line> lines = new ArrayList<>();
        for (Item i : o.lines()) {
            Long product = match(row.channelId(), i);
            record P(String name, int vatRate) {}
            P p = product == null ? null : jdbc.sql("select name, vat_rate from product where id = :p").param("p", product).query(P.class).optional().orElse(null);
            lines.add(new Line(code(i), i.name(), i.qty(), i.price(), i.vatRate() != null ? i.vatRate() : p == null ? 20 : p.vatRate(), p == null ? null : product, p == null ? null : p.name()));
        }
        return new Detail(row, o.email(), o.phone(), o.taxNo(), (nvl(o.address()) + " " + nvl(o.city())).trim(), lines);
    }

    /** Siparişi satışa çevirir; seçilen ürün eşlemeleri hatırlanır. */
    @PostMapping("/orders/{id}/sale")
    Detail sale(@PathVariable Long id, @Valid @RequestBody SaleInput in) {
        tx.executeWithoutResult(s -> convert(id, in.lines() == null ? List.of() : in.lines(), true));
        return order(id);
    }

    @PostMapping("/orders/{id}/ignore")
    void ignore(@PathVariable Long id) {
        if (jdbc.sql("update channel_order set status = 'IGNORED' where id = :id and status = 'NEW'").param("id", id).update() == 0) throw ApiException.rule("Bu sipariş bekleyenler arasında değil");
    }

    @PostMapping("/orders/{id}/restore")
    void restore(@PathVariable Long id) {
        if (jdbc.sql("update channel_order set status = 'NEW', sale_id = null where id = :id and status <> 'NEW'").param("id", id).update() == 0) throw ApiException.rule("Bu sipariş zaten bekleyenler arasında");
    }

    private Order payload(Long id) {
        return json.readValue(jdbc.sql("select payload from channel_order where id = :id").param("id", id).query(String.class).single(), Order.class);
    }

    private static String code(Item i) {
        return i.code() != null && !i.code().isBlank() ? i.code().trim() : i.barcode() != null && !i.barcode().isBlank() ? i.barcode().trim() : cut(nvl(i.name()), 120);
    }

    /** Kalemin ürünü: önce daha önce seçilen eşleme, sonra stok kodu kanalın ürün koduna ya da barkoduna eşit olan ürün. */
    private Long match(Long channelId, Item i) {
        Long known = jdbc.sql("select product_id from channel_item where channel_id = :c and their_code = :k").param("c", channelId).param("k", code(i)).query(Long.class).optional().orElse(null);
        if (known != null) return known;
        for (String k : new String[] {i.code(), i.barcode()})
            if (k != null && !k.isBlank()) {
                Long p = jdbc.sql("select id from product where active and lower(sku) = lower(:k) limit 1").param("k", k.trim()).query(Long.class).optional().orElse(null);
                if (p != null) return p;
            }
        return null;
    }

    /**
     * strict: kullanıcı çeviriyorsa eşleşmeyen kalem hatadır; kendiliğinden çevirmede sipariş bekler (false döner).
     * Tutarlar KDV dahil gelir; satışa KDV hariç birim fiyat yazılır.
     */
    private boolean convert(Long id, List<Mapping> picked, boolean strict) {
        record Head(Long channelId, String status, String orderNo, LocalDate orderDate) {}
        Head h = jdbc.sql("select channel_id, status, order_no, order_date from channel_order where id = :id for update").param("id", id).query(Head.class).optional().orElseThrow(() -> ApiException.notFound("Sipariş"));
        if (!h.status().equals("NEW")) throw ApiException.rule("Bu sipariş bekleyenler arasında değil");
        Saved c = saved(h.channelId());
        Order o = payload(id);
        for (Mapping m : picked)
            if (m.productId() != null && m.code() != null && !m.code().isBlank())
                jdbc.sql("insert into channel_item (channel_id, their_code, product_id) values (:c, :k, :p) on conflict (channel_id, their_code) do update set product_id = excluded.product_id")
                        .param("c", c.id()).param("k", m.code().trim()).param("p", m.productId()).update();
        List<SaleService.LineInput> lines = new ArrayList<>();
        for (Item i : o.lines()) {
            Long product = match(c.id(), i);
            if (product == null) {
                if (strict) throw ApiException.rule("\"" + nvl(i.name()) + "\" kaleminin ürününü seçin");
                return false;
            }
            int vat = i.vatRate() != null ? i.vatRate() : jdbc.sql("select vat_rate from product where id = :p").param("p", product).query(Integer.class).single();
            BigDecimal net = i.price().multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(100 + vat), 4, RoundingMode.HALF_UP);
            lines.add(new SaleService.LineInput(product, null, i.qty(), net, vat));
        }
        if (lines.isEmpty()) {
            if (strict) throw ApiException.rule("Siparişte kalem yok");
            return false;
        }
        long customer = customer(c, o);
        SaleService.Detail sale = sales.create(customer, h.orderDate().isAfter(LocalDate.now()) ? LocalDate.now() : h.orderDate(), null, c.name() + " siparişi " + h.orderNo() + (c.customerMode().equals("ONE") ? " - " + o.buyer() : ""),
                false, c.moveStock() && modules.has(Modules.STOK), false, lines);
        jdbc.sql("update channel_order set status = 'DONE', sale_id = :s where id = :id").param("s", sale.sale().id()).param("id", id).update();
        return true;
    }

    /** ONE: kanalın tek müşteri kartı (pazaryerinde para pazaryerinden gelir). EACH: alıcı başına kart; vergi numarası ya da e-postası aynı olan kart yeniden kullanılır. */
    private long customer(Saved c, Order o) {
        if (c.customerMode().equals("ONE")) {
            if (c.customerId() != null && customers.existsById(c.customerId())) return c.customerId();
            Customer n = new Customer();
            n.setTitle(c.name() + " satışları");
            n.setPaymentDays(0);
            n = customers.save(n);
            jdbc.sql("update sales_channel set customer_id = :c where id = :id").param("c", n.getId()).param("id", c.id()).update();
            return n.getId();
        }
        Long found = o.taxNo() != null && o.taxNo().matches("[0-9]{10,11}") ? jdbc.sql("select id from customer where tax_no = :t order by id limit 1").param("t", o.taxNo()).query(Long.class).optional().orElse(null) : null;
        if (found == null && o.email() != null && o.email().contains("@"))
            found = jdbc.sql("select id from customer where lower(email) = lower(:e) order by id limit 1").param("e", o.email().trim()).query(Long.class).optional().orElse(null);
        if (found != null) return found;
        Customer n = new Customer();
        n.setTitle(cut(o.buyer().isBlank() ? c.name() + " müşterisi" : o.buyer(), 200));
        n.setPaymentDays(0);
        if (o.email() != null && o.email().matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+") && o.email().length() <= 120) n.setEmail(o.email().trim());
        if (o.phone() != null && !o.phone().isBlank()) n.setPhone(cut(o.phone().trim(), 40));
        if (o.address() != null && !o.address().isBlank()) n.setAddress(cut(o.address().trim(), 500));
        if (o.city() != null && !o.city().isBlank()) n.setCity(cut(o.city().trim(), 60));
        return customers.save(n).getId();
    }

    // ---- Kanalların kendi dili

    private List<Order> read(Saved c) {
        String secret = c.secret() == null ? "" : vault.decrypt(c.secret());
        try {
            return switch (c.kind()) {
                case "trendyol" -> trendyol(c, secret);
                case "woocommerce" -> woo(c, secret);
                case "n11" -> n11(c, secret);
                case "hepsiburada" -> hepsiburada(c, secret);
                case "ikas" -> ikas(c, secret);
                case "shopify" -> shopify(c, secret);
                case "amazon" -> amazon(c, secret);
                case "idefix" -> idefix(c, secret);
                default -> throw ApiException.rule("Bu kanal tanınmıyor");
            };
        } catch (RestClientResponseException e) {
            throw ApiException.rule(switch (e.getStatusCode().value()) {
                case 401, 403 -> "Kanal anahtarı kabul etmedi; anahtarı, gizli anahtarı ve satıcı numarasını kontrol edin";
                case 404 -> "Kanalın adresi bulunamadı; adresi kontrol edin";
                case 429 -> "Kanal çok sık istek geldiğini söyledi; birkaç dakika sonra yeniden deneyin";
                default -> "Kanal cevap vermedi (" + e.getStatusCode().value() + ")";
            });
        } catch (ResourceAccessException e) {
            throw ApiException.rule("Kanala ulaşılamadı, biraz sonra yeniden deneyin");
        }
    }

    private RestClient http(String base, String user, String secret) {
        return plain(base).defaultHeader("Authorization", "Basic " + Base64.getEncoder().encodeToString((user + ":" + secret).getBytes(StandardCharsets.UTF_8))).build();
    }

    private RestClient.Builder plain(String base) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(8000);
        f.setReadTimeout(25000);
        return RestClient.builder().requestFactory(f).baseUrl(base).defaultHeader("Accept", "application/json");
    }

    private static LocalDate dayOf(long epochMs) {
        return epochMs <= 0 ? LocalDate.now() : Instant.ofEpochMilli(epochMs).atZone(ZoneId.of("Europe/Istanbul")).toLocalDate();
    }

    /**
     * N11 (resmî belgesine göre, developer.n11.com "Sipariş Listeleme Servisi"): yeni (Created) paketler, son 14 gün; en çok 15 günlük aralık verir.
     * Satır tutarı satıcı indirimlerinden sonraki tutardır (sellerInvoiceAmount); KDV oranı satırda gelir. Fiyatın KDV dahil olduğu belgede yazmıyor, öyle varsayıldı.
     */
    private List<Order> n11(Saved c, String secret) {
        RestClient http = plain(n11Url).defaultHeader("appkey", c.apiKey()).defaultHeader("appsecret", secret).build();
        long end = Instant.now().toEpochMilli(), start = Instant.now().minus(14, ChronoUnit.DAYS).toEpochMilli();
        List<Order> out = new ArrayList<>();
        for (int page = 0; page < 20; page++) {
            int at = page;
            String body = http.get().uri(b -> b.path("/rest/delivery/v1/shipmentPackages").queryParam("status", "Created").queryParam("startDate", start).queryParam("endDate", end).queryParam("page", at).queryParam("size", 100).build())
                    .retrieve().body(String.class);
            JsonNode root = json.readTree(body == null ? "{}" : body);
            for (JsonNode p : root.path("content")) {
                List<Item> lines = new ArrayList<>();
                for (JsonNode l : p.path("lines")) {
                    BigDecimal qty = dec(l, "quantity"), total = dec(l, "sellerInvoiceAmount");
                    if (qty.signum() <= 0) continue;
                    lines.add(new Item(text(l, "stockCode"), text(l, "barcode"), text(l, "productName"), qty, total.signum() > 0 ? total.divide(qty, 4, RoundingMode.HALF_UP) : dec(l, "price"),
                            l.path("vatRate").isNumber() ? l.path("vatRate").asInt() : null));
                }
                JsonNode a = p.path("billingAddress");
                String tax = !text(p, "taxId").isBlank() ? text(p, "taxId") : text(p, "tcIdentityNumber");
                out.add(new Order(text(p, "id"), text(p, "orderNumber"), dayOf(p.path("lastModifiedDate").asLong(0)), !text(p, "customerfullName").isBlank() ? text(p, "customerfullName") : text(a, "fullName"),
                        text(p, "customerEmail"), text(a, "gsm"), tax, (text(a, "address") + " " + text(a, "district")).trim(), text(a, "city"), dec(p, "totalAmount"), lines));
            }
            if (at + 1 >= root.path("totalPages").asInt(1)) break;
        }
        return out;
    }

    /**
     * Hepsiburada: paketlenmeyi bekleyen sipariş kalemleri, sipariş numarasına göre toplanır. Resmî belgesi okunamadı (erişim kapalı);
     * adres, kimlik doğrulama ve alan adları üçüncü kaynaklardan (açık kaynak istemciler) alındı. İlk kullanımda deneme ortamında doğrulanmalı.
     */
    private List<Order> hepsiburada(Saved c, String secret) {
        RestClient http = plain(hepsiburadaUrl).defaultHeader("Authorization", "Basic " + Base64.getEncoder().encodeToString((c.apiKey() + ":" + secret).getBytes(StandardCharsets.UTF_8)))
                .defaultHeader("User-Agent", c.apiKey()).build();
        java.util.Map<String, List<JsonNode>> byOrder = new java.util.LinkedHashMap<>();
        for (int offset = 0; offset < 1000; offset += 50) {
            int at = offset;
            String body = http.get().uri(b -> b.path("/orders/merchantid/{m}").queryParam("offset", at).queryParam("limit", 50).build(c.sellerId())).retrieve().body(String.class);
            JsonNode root = json.readTree(body == null ? "{}" : body), items = root.isArray() ? root : root.path("items");
            for (JsonNode i : items) byOrder.computeIfAbsent(text(i, "orderNumber"), k -> new ArrayList<>()).add(i);
            if (items.size() < 50) break;
        }
        List<Order> out = new ArrayList<>();
        byOrder.forEach((no, items) -> {
            if (no.isBlank()) return;
            List<Item> lines = new ArrayList<>();
            BigDecimal total = BigDecimal.ZERO;
            for (JsonNode i : items) {
                BigDecimal qty = dec(i, "quantity"), line = dec(i.path("totalPrice"), "amount"), unit = dec(i.path("unitPrice"), "amount");
                if (qty.signum() <= 0) continue;
                BigDecimal gross = line.signum() > 0 ? line.divide(qty, 4, RoundingMode.HALF_UP) : unit;
                total = total.add(gross.multiply(qty));
                lines.add(new Item(text(i, "merchantSku"), !text(i, "barcode").isBlank() ? text(i, "barcode") : text(i, "sku"), text(i, "name"), qty, gross, i.path("vatRate").isNumber() ? i.path("vatRate").asInt() : null));
            }
            JsonNode first = items.get(0);
            String day = text(first, "orderDate");
            LocalDate date;
            try {
                date = day.length() >= 10 ? LocalDate.parse(day.substring(0, 10)) : LocalDate.now();
            } catch (RuntimeException e) {
                date = LocalDate.now();
            }
            out.add(new Order(no, no, date, text(first, "customerName"), "", "", "", "", "", total.setScale(2, RoundingMode.HALF_UP), lines));
        });
        return out;
    }

    /**
     * ikas (resmî belgesine göre): mağazanın özel uygulamasıyla anahtar alınır, siparişler GraphQL ile okunur. Ödemesi alınmış, son 30 günün siparişleri alınır.
     * Sayfalama biçimi ve fiyatın KDV dahil olup olmadığı belgede açık değil: sayfalamalı sorgu reddedilirse sayfalamasız sorulur; fiyat KDV dahil varsayıldı.
     */
    private List<Order> ikas(Saved c, String secret) {
        String store = outbound.check(c.url(), !tenants.enabled()).toString().replaceAll("/+$", "");
        org.springframework.util.LinkedMultiValueMap<String, String> form = new org.springframework.util.LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", c.apiKey());
        form.add("client_secret", secret);
        String got = plain(store).build().post().uri("/api/admin/oauth/token").contentType(org.springframework.http.MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(String.class);
        String token = text(json.readTree(got == null ? "{}" : got), "access_token");
        if (token.isBlank()) throw ApiException.rule("ikas anahtar vermedi; uygulama kimliğini ve şifresini kontrol edin");
        RestClient http = plain(ikasUrl).defaultHeader("Authorization", "Bearer " + token).build();
        String fields = "data { id orderNumber orderedAt status orderPaymentStatus totalFinalPrice currencyCode customer { firstName lastName fullName email phone } "
                + "billingAddress { firstName lastName addressLine1 addressLine2 company phone taxNumber identityNumber city { name } district { name } } "
                + "orderLineItems { quantity price finalPrice taxValue variant { name sku barcodeList } } }";
        JsonNode root = null;
        for (String query : List.of("{ listOrder(pagination: {limit: 100, page: 1}, sort: \"-orderedAt\") { " + fields + " } }", "{ listOrder { " + fields + " } }")) {
            String body = http.post().uri("/api/v1/admin/graphql").contentType(org.springframework.http.MediaType.APPLICATION_JSON).body(java.util.Map.of("query", query)).retrieve().body(String.class);
            root = json.readTree(body == null ? "{}" : body);
            if (!root.path("data").path("listOrder").path("data").isMissingNode()) break;
        }
        JsonNode list = root.path("data").path("listOrder").path("data");
        if (!list.isArray()) throw ApiException.rule("ikas siparişleri vermedi" + (root.path("errors").isArray() && !root.path("errors").isEmpty() ? ": " + cut(text(root.path("errors").get(0), "message"), 200) : ""));
        long since = Instant.now().minus(30, ChronoUnit.DAYS).toEpochMilli();
        List<Order> out = new ArrayList<>();
        for (JsonNode p : list) {
            if (p.path("orderedAt").asLong(0) < since || !text(p, "orderPaymentStatus").equals("PAID") || text(p, "status").contains("CANCEL") || text(p, "status").contains("REFUND")) continue;
            List<Item> lines = new ArrayList<>();
            for (JsonNode l : p.path("orderLineItems")) {
                BigDecimal qty = dec(l, "quantity"), price = dec(l, "finalPrice").signum() > 0 ? dec(l, "finalPrice") : dec(l, "price");
                if (qty.signum() <= 0) continue;
                JsonNode v = l.path("variant"), tax = l.path("taxValue");
                String barcode = v.path("barcodeList").isArray() && !v.path("barcodeList").isEmpty() ? v.path("barcodeList").get(0).asString("") : "";
                lines.add(new Item(text(v, "sku"), barcode, text(v, "name"), qty, price, tax.isNumber() && tax.asDouble() >= 0 && tax.asDouble() <= 100 ? (int) Math.round(tax.asDouble()) : null));
            }
            JsonNode a = p.path("billingAddress"), u = p.path("customer");
            String buyer = !text(a, "company").isBlank() ? text(a, "company") : !text(u, "fullName").isBlank() ? text(u, "fullName") : (text(u, "firstName") + " " + text(u, "lastName")).trim();
            String tax = !text(a, "taxNumber").isBlank() ? text(a, "taxNumber") : text(a, "identityNumber");
            out.add(new Order(text(p, "id"), text(p, "orderNumber"), dayOf(p.path("orderedAt").asLong(0)), buyer, text(u, "email"), !text(u, "phone").isBlank() ? text(u, "phone") : text(a, "phone"), tax,
                    (text(a, "addressLine1") + " " + text(a, "addressLine2") + " " + text(a.path("district"), "name")).trim(), text(a.path("city"), "name"), dec(p, "totalFinalPrice"), lines));
        }
        return out;
    }

    /**
     * Shopify (Admin REST, resmî belgesine göre; Shopify bu arayüzü "eski" sayıyor ama mağazanın kendi uygulaması kullanabiliyor): ödemesi alınmış açık siparişler, son 30 gün, en çok 250.
     * Fiyat KDV dahil değilse (taxes_included kapalı) satırın vergi oranı eklenir; indirim satırdan düşülür.
     */
    private List<Order> shopify(Saved c, String secret) {
        String base = outbound.check(c.url(), !tenants.enabled()).toString().replaceAll("/+$", "");
        String body = plain(base).defaultHeader("X-Shopify-Access-Token", secret).build().get().uri(b -> b.path("/admin/api/2026-10/orders.json").queryParam("status", "open").queryParam("financial_status", "paid")
                .queryParam("created_at_min", LocalDate.now().minusDays(30) + "T00:00:00Z").queryParam("limit", 250).build()).retrieve().body(String.class);
        List<Order> out = new ArrayList<>();
        for (JsonNode p : json.readTree(body == null ? "{}" : body).path("orders")) {
            boolean included = p.path("taxes_included").asBoolean(false);
            List<Item> lines = new ArrayList<>();
            for (JsonNode l : p.path("line_items")) {
                BigDecimal qty = dec(l, "quantity");
                if (qty.signum() <= 0) continue;
                BigDecimal rate = BigDecimal.ZERO;
                for (JsonNode t : l.path("tax_lines")) rate = rate.add(dec(t, "rate"));
                BigDecimal unit = dec(l, "price").subtract(dec(l, "total_discount").divide(qty, 4, RoundingMode.HALF_UP));
                if (!included) unit = unit.multiply(BigDecimal.ONE.add(rate)).setScale(4, RoundingMode.HALF_UP);
                lines.add(new Item(text(l, "sku"), "", !text(l, "name").isBlank() ? text(l, "name") : text(l, "title"), qty, unit, rate.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.HALF_UP).intValue()));
            }
            JsonNode a = p.path("billing_address"), u = p.path("customer");
            String buyer = !text(a, "company").isBlank() ? text(a, "company") : !text(a, "name").isBlank() ? text(a, "name") : (text(u, "first_name") + " " + text(u, "last_name")).trim();
            String day = text(p, "created_at");
            out.add(new Order(text(p, "id"), !text(p, "name").isBlank() ? text(p, "name") : text(p, "order_number"), day.length() >= 10 ? LocalDate.parse(day.substring(0, 10)) : LocalDate.now(), buyer,
                    !text(p, "email").isBlank() ? text(p, "email") : text(u, "email"), !text(p, "phone").isBlank() ? text(p, "phone") : text(a, "phone"), "", (text(a, "address1") + " " + text(a, "address2")).trim(), text(a, "city"),
                    dec(p, "total_price"), lines));
        }
        return out;
    }

    /**
     * Amazon (SP-API, Orders 2026-01-01; resmî belgesine göre): satıcının kendi hesabı için açtığı özel uygulamayla. Gönderilmeyi bekleyen, satıcının gönderdiği siparişler, son 14 gün.
     * Satır tutarı gelir dökümünden hesaplanır: ürün + vergi - indirim (belgedeki örnekte ürün tutarı vergisizdir; Türkiye pazarında da öyle olduğu varsayıldı).
     * Alıcının adı ve adresi Amazon'da ayrı (kısıtlı) role bağlıdır; gelmezse "Amazon müşterisi" yazılır. İstek sınırı düşüktür (yaklaşık üç dakikada bir), bu yüzden en çok üç sayfa okunur.
     * Varsayılan adres Avrupa bölgesidir (Türkiye dahil); başka bölge için derli.amazon-url değişir.
     */
    private List<Order> amazon(Saved c, String secret) {
        org.springframework.util.LinkedMultiValueMap<String, String> form = new org.springframework.util.LinkedMultiValueMap<>();
        form.add("grant_type", "refresh_token");
        form.add("refresh_token", c.token() == null ? "" : vault.decrypt(c.token()));
        form.add("client_id", c.apiKey());
        form.add("client_secret", secret);
        String got = plain(amazonAuthUrl).build().post().uri("/auth/o2/token").contentType(org.springframework.http.MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(String.class);
        String token = text(json.readTree(got == null ? "{}" : got), "access_token");
        if (token.isBlank()) throw ApiException.rule("Amazon anahtar vermedi; uygulama kimliğini, şifresini ve yenileme anahtarını kontrol edin");
        RestClient http = plain(amazonUrl).defaultHeader("x-amz-access-token", token).defaultHeader("User-Agent", "Derlip/1.0 (Language=Java)").build();
        String after = Instant.now().minus(14, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS).toString();
        List<Order> out = new ArrayList<>();
        String next = null;
        for (int page = 0; page < 3; page++) {
            String at = next;
            String body = http.get().uri(b -> {
                b.path("/orders/2026-01-01/orders").queryParam("marketplaceIds", c.sellerId()).queryParam("createdAfter", after).queryParam("fulfillmentStatuses", "UNSHIPPED,PARTIALLY_SHIPPED")
                        .queryParam("fulfilledBy", "MERCHANT").queryParam("includedData", "BUYER,RECIPIENT,PROCEEDS").queryParam("maxResultsPerPage", 100);
                if (at != null) b.queryParam("paginationToken", "{t}");
                return at == null ? b.build() : b.build(at);
            }).retrieve().body(String.class);
            JsonNode root = json.readTree(body == null ? "{}" : body);
            for (JsonNode p : root.path("orders")) {
                List<Item> lines = new ArrayList<>();
                BigDecimal sum = BigDecimal.ZERO;
                for (JsonNode l : p.path("orderItems")) {
                    BigDecimal qty = dec(l, "quantityOrdered");
                    if (qty.signum() <= 0) continue;
                    BigDecimal item = BigDecimal.ZERO, tax = BigDecimal.ZERO, discount = BigDecimal.ZERO;
                    for (JsonNode d : l.path("proceeds").path("breakdowns")) {
                        BigDecimal v = dec(d.path("subtotal"), "amount");
                        switch (text(d, "type")) {
                            case "ITEM" -> item = item.add(v);
                            case "TAX" -> tax = tax.add(v);
                            case "DISCOUNT" -> discount = discount.add(v.abs());
                            default -> { }
                        }
                    }
                    JsonNode product = l.path("product");
                    BigDecimal net = item.subtract(discount), gross;
                    Integer rate = null;
                    if (item.signum() > 0) {
                        gross = net.add(tax).divide(qty, 4, RoundingMode.HALF_UP);
                        if (net.signum() > 0) rate = tax.multiply(BigDecimal.valueOf(100)).divide(net, 0, RoundingMode.HALF_UP).intValue();
                    } else gross = dec(product.path("price").path("unitPrice"), "amount");
                    sum = sum.add(gross.multiply(qty));
                    lines.add(new Item(text(product, "sellerSku"), text(product, "asin"), text(product, "title"), qty, gross, rate));
                }
                JsonNode a = p.path("recipient").path("deliveryAddress"), buyer = p.path("buyer");
                String name = !text(buyer, "buyerCompanyName").isBlank() ? text(buyer, "buyerCompanyName") : !text(buyer, "buyerName").isBlank() ? text(buyer, "buyerName") : !text(a, "name").isBlank() ? text(a, "name") : "Amazon müşterisi";
                String day = text(p, "createdTime");
                BigDecimal total = dec(p.path("proceeds").path("grandTotal"), "amount");
                out.add(new Order(text(p, "orderId"), text(p, "orderId"), day.length() >= 10 ? LocalDate.parse(day.substring(0, 10)) : LocalDate.now(), name, text(buyer, "buyerEmail"), text(a, "phone"), "",
                        (text(a, "addressLine1") + " " + text(a, "addressLine2") + " " + text(a, "districtOrCounty")).trim(), text(a, "city"), total.signum() > 0 ? total : sum.setScale(2, RoundingMode.HALF_UP), lines));
            }
            next = text(root.path("pagination"), "nextToken");
            if (next.isBlank()) break;
        }
        return out;
    }

    /**
     * idefix (resmî belgesine göre, developer.idefix.com): yeni (created) sevkiyatlar, son 14 gün. Kimlik X-API-KEY başlığında gider (anahtar:gizli anahtar, base64).
     * Belgede kalemde adet alanı yoktur; aynı ürünün her satırı bir adet sayılır ve toplanır (ilk gerçek siparişte doğrulanmalı). Fiyat KDV dahil varsayıldı.
     */
    private List<Order> idefix(Saved c, String secret) {
        RestClient http = plain(idefixUrl).defaultHeader("X-API-KEY", Base64.getEncoder().encodeToString((c.apiKey() + ":" + secret).getBytes(StandardCharsets.UTF_8))).build();
        String start = java.time.LocalDateTime.now().minusDays(14).format(java.time.format.DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"));
        List<Order> out = new ArrayList<>();
        for (int page = 1; page <= 20; page++) {
            int at = page;
            String body = http.get().uri(b -> b.path("/oms/{v}/list").queryParam("state", "created").queryParam("startDate", "{d}").queryParam("page", at).queryParam("limit", 50).build(c.sellerId(), start)).retrieve().body(String.class);
            JsonNode root = json.readTree(body == null ? "{}" : body);
            for (JsonNode p : root.path("items")) {
                java.util.Map<String, Item> lines = new java.util.LinkedHashMap<>();
                for (JsonNode l : p.path("items")) {
                    BigDecimal qty = l.path("quantity").isNumber() ? dec(l, "quantity") : BigDecimal.ONE, price = dec(l, "discountedTotalPrice").signum() > 0 ? dec(l, "discountedTotalPrice") : dec(l, "price");
                    BigDecimal unit = l.path("quantity").isNumber() && qty.signum() > 0 ? price.divide(qty, 4, RoundingMode.HALF_UP) : price;
                    String key = text(l, "merchantSku") + "|" + text(l, "barcode") + "|" + unit;
                    Item old = lines.get(key);
                    lines.put(key, new Item(text(l, "merchantSku"), text(l, "barcode"), text(l, "productName"), old == null ? qty : old.qty().add(qty), unit, l.path("vatRate").isNumber() ? l.path("vatRate").asInt() : null));
                }
                JsonNode a = p.path("invoiceAddress");
                String buyer = a.path("isCommercial").asBoolean(false) && !text(a, "company").isBlank() ? text(a, "company") : !text(p, "customerContactName").isBlank() ? text(p, "customerContactName") : text(a, "fullName");
                String tax = !text(a, "taxNumber").isBlank() ? text(a, "taxNumber") : text(a, "identificationNumber");
                String day = text(p, "orderDate");
                out.add(new Order(text(p, "id"), text(p, "orderNumber"), day.length() >= 10 ? LocalDate.parse(day.substring(0, 10)) : LocalDate.now(), buyer, text(p, "customerContactMail"), text(a, "phone"), tax,
                        !text(a, "fullAddress").isBlank() ? text(a, "fullAddress") : (text(a, "address1") + " " + text(a, "county")).trim(), text(a, "city"),
                        dec(p, "discountedTotalPrice").signum() > 0 ? dec(p, "discountedTotalPrice") : dec(p, "totalPrice"), new ArrayList<>(lines.values())));
            }
            if (at >= root.path("pageCount").asInt(1)) break;
        }
        return out;
    }

    @org.springframework.beans.factory.annotation.Value("${derli.amazon-auth-url:https://api.amazon.com}")
    private String amazonAuthUrl;
    @org.springframework.beans.factory.annotation.Value("${derli.amazon-url:https://sellingpartnerapi-eu.amazon.com}")
    private String amazonUrl;
    @org.springframework.beans.factory.annotation.Value("${derli.idefix-url:https://merchantapi.idefix.com}")
    private String idefixUrl;
    @org.springframework.beans.factory.annotation.Value("${derli.n11-url:https://api.n11.com}")
    private String n11Url;
    @org.springframework.beans.factory.annotation.Value("${derli.hepsiburada-url:https://oms-external.hepsiburada.com}")
    private String hepsiburadaUrl;
    @org.springframework.beans.factory.annotation.Value("${derli.ikas-url:https://api.myikas.com}")
    private String ikasUrl;

    /**
     * Trendyol: işlenmeyi bekleyen (Created) sipariş paketleri, son 13 gün. Resmî belgesine göre yazıldı; gerçek hesapla denenmedi.
     * Adres: derli.trendyol-url ile değiştirilebilir (deneme ortamı). Tutarlar KDV dahildir, kalemde KDV oranı gelmez (ürünün oranı kullanılır).
     */
    private List<Order> trendyol(Saved c, String secret) {
        RestClient http = http(trendyolUrl, c.apiKey(), secret);
        long end = Instant.now().toEpochMilli(), start = Instant.now().minus(13, ChronoUnit.DAYS).toEpochMilli();
        List<Order> out = new ArrayList<>();
        for (int page = 0; page < 10; page++) {
            int at = page;
            String body = http.get().uri(b -> b.path("/order/sellers/{s}/orders").queryParam("status", "Created").queryParam("startDate", start).queryParam("endDate", end).queryParam("page", at).queryParam("size", 200)
                    .queryParam("orderByField", "CreatedDate").queryParam("orderByDirection", "DESC").build(c.sellerId())).header("User-Agent", c.sellerId() + " - SelfIntegration").retrieve().body(String.class);
            JsonNode root = json.readTree(body == null ? "{}" : body);
            for (JsonNode p : root.path("content")) {
                List<Item> lines = new ArrayList<>();
                for (JsonNode l : p.path("lines"))
                    lines.add(new Item(text(l, "merchantSku"), text(l, "barcode"), text(l, "productName"), dec(l, "quantity"), dec(l, "price"), null));
                JsonNode a = p.path("invoiceAddress");
                long when = p.path("orderDate").asLong(0);
                if (when == 0 && p.path("packageHistory").isArray() && !p.path("packageHistory").isEmpty()) when = p.path("packageHistory").get(0).path("createdDate").asLong(0);
                String buyer = (text(p, "customerFirstName") + " " + text(p, "customerLastName")).trim();
                String tax = !text(p, "taxNumber").isBlank() ? text(p, "taxNumber") : text(p, "customerTckn");
                out.add(new Order(text(p, "id"), text(p, "orderNumber"), when == 0 ? LocalDate.now() : Instant.ofEpochMilli(when).atZone(ZoneId.of("Europe/Istanbul")).toLocalDate(),
                        buyer.isBlank() ? text(a, "fullName") : buyer, text(p, "customerEmail"), "", tax, !text(a, "fullAddress").isBlank() ? text(a, "fullAddress") : (text(a, "address1") + " " + text(a, "district")).trim(),
                        text(a, "city"), dec(p, "totalPrice"), lines));
            }
            if (at + 1 >= root.path("totalPages").asInt(1)) break;
        }
        return out;
    }

    /** WooCommerce (REST v3): "hazırlanıyor" durumundaki siparişler, son 30 gün. Satır tutarı KDV hariç gelir; KDV dahil birim fiyat ve oran oradan hesaplanır. */
    private List<Order> woo(Saved c, String secret) {
        String base = outbound.check(c.url(), !tenants.enabled()).toString().replaceAll("/+$", "");
        RestClient http = http(base, c.apiKey(), secret);
        String after = LocalDate.now().minusDays(30) + "T00:00:00";
        List<Order> out = new ArrayList<>();
        for (int page = 1; page <= 10; page++) {
            int at = page;
            String body = http.get().uri(b -> b.path("/wp-json/wc/v3/orders").queryParam("status", "processing").queryParam("after", after).queryParam("per_page", 50).queryParam("page", at).build()).retrieve().body(String.class);
            JsonNode root = json.readTree(body == null ? "[]" : body);
            if (!root.isArray()) throw ApiException.rule("Site beklenen cevabı vermedi; adresin WooCommerce kurulu site olduğundan emin olun");
            for (JsonNode p : root) {
                List<Item> lines = new ArrayList<>();
                for (JsonNode l : p.path("line_items")) {
                    BigDecimal qty = dec(l, "quantity"), net = dec(l, "total"), tax = dec(l, "total_tax");
                    if (qty.signum() <= 0) continue;
                    int rate = net.signum() == 0 ? 0 : tax.multiply(BigDecimal.valueOf(100)).divide(net, 0, RoundingMode.HALF_UP).intValue();
                    lines.add(new Item(text(l, "sku"), "", text(l, "name"), qty, net.add(tax).divide(qty, 4, RoundingMode.HALF_UP), rate));
                }
                JsonNode b = p.path("billing");
                String buyer = !text(b, "company").isBlank() ? text(b, "company") : (text(b, "first_name") + " " + text(b, "last_name")).trim();
                String day = text(p, "date_created");
                out.add(new Order(text(p, "id"), !text(p, "number").isBlank() ? text(p, "number") : text(p, "id"), day.length() >= 10 ? LocalDate.parse(day.substring(0, 10)) : LocalDate.now(), buyer, text(b, "email"), text(b, "phone"),
                        "", (text(b, "address_1") + " " + text(b, "address_2")).trim(), text(b, "city"), dec(p, "total"), lines));
            }
            if (root.size() < 50) break;
        }
        return out;
    }

    @org.springframework.beans.factory.annotation.Value("${derli.trendyol-url:https://apigw.trendyol.com/integration}")
    private String trendyolUrl;

    private static String text(JsonNode n, String field) {
        JsonNode v = n.path(field);
        return v.isMissingNode() || v.isNull() ? "" : v.asString("").trim();
    }

    private static BigDecimal dec(JsonNode n, String field) {
        try {
            String s = text(n, field);
            return s.isBlank() ? BigDecimal.ZERO : new BigDecimal(s);
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
    }

    private static String nvl(String s) {
        return s == null ? "" : s;
    }

    private static String nul(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String cut(String s, int max) {
        return s == null ? "" : s.length() <= max ? s : s.substring(0, max);
    }
}
