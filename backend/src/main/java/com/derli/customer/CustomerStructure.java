package com.derli.customer;

import com.derli.common.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.Types;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Müşterinin yapısı: firma grubu (aynı sahibin ayrı vergi numaralı firmaları), şubeler (aynı firma, farklı adres) ve yetkili kişiler.
 * Hiçbiri cariyi değiştirmez: borç ve tahsilat her zaman firmanın kendi hesabına yazılır, şube borcu belgelerden hesaplanan bir görünümdür.
 */
@RestController
@RequestMapping("/api/customers")
@RequiredArgsConstructor
@Transactional
public class CustomerStructure {
    private final JdbcClient jdbc;
    private final Balances balances;
    private final com.derli.security.Access access;
    private final com.derli.collab.Activity activity;
    private final Statements statements;

    public record FirmGroup(Long id, String name, long count) {}
    public record NameInput(@NotBlank @Size(max = 120) String name) {}

    /** open: şubenin belgelerinde kalan borç. devices: şubedeki etkin cihaz sayısı. */
    public record Site(Long id, Long customerId, String name, String address, String district, String city, String payAccount, boolean active, BigDecimal open, long devices) {}
    public record SiteInput(@NotBlank @Size(max = 120) String name, @Size(max = 500) String address, @Size(max = 60) String district, @Size(max = 60) String city,
                            @Size(max = 160) String payAccount, boolean active) {}

    public record Contact(Long id, Long siteId, String siteName, String name, String role, String phone, String email) {}
    public record ContactInput(@NotBlank @Size(max = 120) String name, @Size(max = 80) String role, @Size(max = 40) String phone, @Email @Size(max = 120) String email, Long siteId) {}

    @GetMapping("/groups")
    List<FirmGroup> groups() {
        return jdbc.sql("select g.id, g.name, (select count(*) from customer c where c.firm_group_id = g.id) as count from firm_group g order by tr_norm(g.name)").query(FirmGroup.class).list();
    }

    @PutMapping("/groups/{id}")
    void renameGroup(@PathVariable Long id, @Valid @RequestBody NameInput in) {
        if (jdbc.sql("select count(*) from firm_group where tr_norm(name) = tr_norm(:n) and id <> :i").param("n", in.name().trim()).param("i", id).query(Long.class).single() > 0)
            throw ApiException.rule("Bu adda bir firma grubu zaten var");
        if (jdbc.sql("update firm_group set name = :n where id = :i").param("n", in.name().trim()).param("i", id).update() == 0) throw ApiException.notFound("Firma grubu");
    }

    /** Grup silinince firmalar silinmez, yalnızca gruptan çıkar. */
    @DeleteMapping("/groups/{id}")
    void deleteGroup(@PathVariable Long id) {
        jdbc.sql("update customer set firm_group_id = null where firm_group_id = :i").param("i", id).update();
        if (jdbc.sql("delete from firm_group where id = :i").param("i", id).update() == 0) throw ApiException.notFound("Firma grubu");
    }

    /** Grubun ekstresi: her firmanın hareketleri ayrı ayrı; cariler birbirine karışmaz. */
    @GetMapping("/groups/{id}/statement")
    List<Statements.GroupPart> groupStatement(@PathVariable Long id, @RequestParam(required = false) java.time.LocalDate from, @RequestParam(required = false) java.time.LocalDate to,
                                              @RequestParam(defaultValue = "false") boolean open) {
        return statements.ofGroup(id, from, to, open);
    }

    /** Daha önce yazılmış referans adları; yeni müşteri girerken öneri olarak çıkar. */
    @GetMapping("/referrers")
    List<String> referrers() {
        return jdbc.sql("select distinct referrer_name from customer where referrer_name is not null order by 1").query(String.class).list();
    }

    @GetMapping("/{id}/sites")
    List<Site> sites(@PathVariable Long id) {
        Map<Long, BigDecimal> open = openBySite(id);
        return jdbc.sql("""
                select s.id, s.customer_id, s.name, s.address, s.district, s.city, s.pay_account, s.active, cast(0 as numeric) as open,
                       (select count(*) from device d where d.site_id = s.id and d.active) as devices
                from customer_site s where s.customer_id = :c order by s.active desc, tr_norm(s.name)
                """).param("c", id).query(Site.class).list().stream()
                .map(s -> new Site(s.id(), s.customerId(), s.name(), s.address(), s.district(), s.city(), s.payAccount(), s.active(), open.getOrDefault(s.id(), BigDecimal.ZERO), s.devices())).toList();
    }

    /** Şubenin açık borcu: o şubeye ait belgelerde (fatura, faturasız satış, faturasız servis) kalan tutarların toplamı. */
    private Map<Long, BigDecimal> openBySite(Long customerId) {
        Map<Long, BigDecimal> out = new HashMap<>();
        if (!access.has("musteri.cari")) return out; // borcu göremeyene şubenin açık borcu da gitmez
        Balances.Opens o = balances.open(customerId);
        add(out, o.invoices(), "select id, site_id from invoice where customer_id = :c and site_id is not null and status = 'ISSUED'", customerId);
        add(out, o.sales(), "select id, site_id from sale_order where customer_id = :c and site_id is not null and status = 'DONE' and source_kind is null", customerId);
        add(out, o.tickets(), "select id, site_id from ticket where customer_id = :c and site_id is not null and closed_unbilled", customerId);
        return out;
    }

    private void add(Map<Long, BigDecimal> out, Map<Long, BigDecimal> open, String sql, Long customerId) {
        jdbc.sql(sql).param("c", customerId).query((rs, i) -> out.merge(rs.getLong(2), open.getOrDefault(rs.getLong(1), BigDecimal.ZERO), BigDecimal::add)).list();
    }

    @PostMapping("/{id}/sites")
    void addSite(@PathVariable Long id, @Valid @RequestBody SiteInput in) {
        customer(id);
        site(jdbc.sql("insert into customer_site (customer_id, name, address, district, city, pay_account, active) values (:c, :n, :a, :d, :ci, :p, :ac)").param("c", id), in).update();
        activity.log("CUSTOMER", id, "Şube eklendi: " + in.name().trim());
    }

    @PutMapping("/{id}/sites/{siteId}")
    void updateSite(@PathVariable Long id, @PathVariable Long siteId, @Valid @RequestBody SiteInput in) {
        if (site(jdbc.sql("update customer_site set name = :n, address = :a, district = :d, city = :ci, pay_account = :p, active = :ac where id = :s and customer_id = :c").param("s", siteId).param("c", id), in).update() == 0)
            throw ApiException.notFound("Şube");
    }

    /** Cihazı ya da belgesi olan şube silinmez, pasife alınır. */
    @DeleteMapping("/{id}/sites/{siteId}")
    void deleteSite(@PathVariable Long id, @PathVariable Long siteId) {
        long used = jdbc.sql("""
                select (select count(*) from device where site_id = :s) + (select count(*) from ticket where site_id = :s)
                     + (select count(*) from sale_order where site_id = :s) + (select count(*) from invoice where site_id = :s)
                """).param("s", siteId).query(Long.class).single();
        if (used > 0) throw ApiException.rule("Bu şubenin cihazı ya da belgesi var, silmek yerine pasife alın");
        if (jdbc.sql("delete from customer_site where id = :s and customer_id = :c").param("s", siteId).param("c", id).update() == 0) throw ApiException.notFound("Şube");
    }

    @GetMapping("/{id}/contacts")
    List<Contact> contacts(@PathVariable Long id) {
        return jdbc.sql("""
                select k.id, k.site_id, s.name as site_name, k.name, k.role, k.phone, k.email
                from customer_contact k left join customer_site s on s.id = k.site_id where k.customer_id = :c order by tr_norm(k.name)
                """).param("c", id).query(Contact.class).list();
    }

    @PostMapping("/{id}/contacts")
    void addContact(@PathVariable Long id, @Valid @RequestBody ContactInput in) {
        customer(id);
        contact(jdbc.sql("insert into customer_contact (customer_id, site_id, name, role, phone, email) values (:c, :s, :n, :r, :p, :e)").param("c", id), id, in).update();
    }

    @PutMapping("/{id}/contacts/{contactId}")
    void updateContact(@PathVariable Long id, @PathVariable Long contactId, @Valid @RequestBody ContactInput in) {
        if (contact(jdbc.sql("update customer_contact set site_id = :s, name = :n, role = :r, phone = :p, email = :e where id = :k and customer_id = :c").param("k", contactId).param("c", id), id, in).update() == 0)
            throw ApiException.notFound("Kişi");
    }

    @DeleteMapping("/{id}/contacts/{contactId}")
    void deleteContact(@PathVariable Long id, @PathVariable Long contactId) {
        if (jdbc.sql("delete from customer_contact where id = :k and customer_id = :c").param("k", contactId).param("c", id).update() == 0) throw ApiException.notFound("Kişi");
    }

    /** Şube bu müşterinin değilse hata; şube seçilen her yerde (cihaz, satış) kullanılır. */
    public void requireSite(Long customerId, Long siteId) {
        if (siteId != null && jdbc.sql("select count(*) from customer_site where id = :s and customer_id = :c").param("s", siteId).param("c", customerId).query(Long.class).single() == 0)
            throw ApiException.rule("Seçilen şube bu müşteriye ait değil");
    }

    private void customer(Long id) {
        if (jdbc.sql("select count(*) from customer where id = :i").param("i", id).query(Long.class).single() == 0) throw ApiException.notFound("Müşteri");
    }

    private static JdbcClient.StatementSpec site(JdbcClient.StatementSpec q, SiteInput in) {
        return q.param("n", in.name().trim()).param("a", blank(in.address()), Types.VARCHAR).param("d", blank(in.district()), Types.VARCHAR).param("ci", blank(in.city()), Types.VARCHAR)
                .param("p", blank(in.payAccount()), Types.VARCHAR).param("ac", in.active());
    }

    private JdbcClient.StatementSpec contact(JdbcClient.StatementSpec q, Long customerId, ContactInput in) {
        requireSite(customerId, in.siteId());
        return q.param("s", in.siteId(), Types.BIGINT).param("n", in.name().trim()).param("r", blank(in.role()), Types.VARCHAR).param("p", blank(in.phone()), Types.VARCHAR).param("e", blank(in.email()), Types.VARCHAR);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
