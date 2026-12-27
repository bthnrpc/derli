package com.derli.stock;

import com.derli.common.ApiException;
import com.derli.common.BranchScope;
import com.derli.security.Access;
import com.derli.security.AppUser;
import com.derli.security.CurrentUser;
import com.derli.settings.Features;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Depolar (Stok'un ek özelliği "depo"): şubenin içindeki stok yerleri (mağaza, arka depo, servis aracı). Şube stoğu depolara dağılır ve toplamı
 * her zaman şube stoğuna eşittir; bunu StockService sağlar, burası yalnızca tanım, dağılım, transfer ve depo sayımıdır.
 * Girişte ve çıkışta depo sorulmaz: işlemi yapan kullanıcının deposu (yoksa şubenin ana deposu) kullanılır, çıkışta o depoda yoksa şubenin diğer
 * depolarından düşülür. Böylece satış, servis ve alış ekranları değişmeden çalışır.
 */
@RestController
@RequestMapping("/api/depots")
@RequiredArgsConstructor
@Transactional
public class DepotController {
    private final JdbcClient jdbc;
    private final Features features;
    private final StockService stock;
    private final Access access;
    private final CurrentUser currentUser;

    public record Depot(Long id, Long branchId, String branchName, String name, boolean main, boolean active, long products, BigDecimal value, String users) {}
    public record Line(Long productId, String sku, String name, String unit, BigDecimal qty) {}
    public record Detail(Depot depot, List<Line> lines, List<Long> userIds) {}
    public record Share(Long warehouseId, String name, BigDecimal qty) {}
    public record Input(Long branchId, @NotBlank @Size(max = 80) String name, Boolean active) {}
    public record Transfer(@NotNull Long productId, @NotNull Long fromId, @NotNull Long toId, @NotNull @Positive @Digits(integer = 12, fraction = 3) BigDecimal qty, @Size(max = 500) String note) {}
    public record Count(@NotNull Long productId, @NotNull Long warehouseId, @NotNull @PositiveOrZero @Digits(integer = 12, fraction = 3) BigDecimal counted, @NotBlank @Size(max = 500) String note) {}
    public record Users(@NotNull List<Long> userIds) {}
    public record UserOption(Long id, String name, Long warehouseId) {}

    private static final String SELECT = """
            select w.id, w.branch_id, case when (select count(*) from branch) > 1 then b.name else null end as branch_name, w.name, w.main, w.active,
                   (select count(*) from warehouse_stock s where s.warehouse_id = w.id and s.qty <> 0) as products,
                   (select coalesce(sum(s.qty * p.avg_cost), 0) from warehouse_stock s join product p on p.id = s.product_id where s.warehouse_id = w.id) as value,
                   (select string_agg(u.full_name, ', ' order by u.full_name) from app_user u where u.warehouse_id = w.id and u.active) as users
            from warehouse w join branch b on b.id = w.branch_id
            """;

    @GetMapping
    @Transactional(readOnly = true)
    List<Depot> list() {
        features.require(Features.DEPO);
        boolean cost = access.has("stok.maliyet");
        return jdbc.sql(SELECT + " where (:all or w.branch_id in (:branches)) order by b.id, w.main desc, w.name").param("all", BranchScope.all()).param("branches", BranchScope.ids()).query(Depot.class).list().stream()
                .map(d -> cost ? d : new Depot(d.id(), d.branchId(), d.branchName(), d.name(), d.main(), d.active(), d.products(), null, d.users())).toList();
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    Detail get(@PathVariable Long id) {
        features.require(Features.DEPO);
        Depot d = jdbc.sql(SELECT + " where w.id = :id").param("id", id).query(Depot.class).optional().orElseThrow(() -> ApiException.notFound("Depo"));
        BranchScope.guard(d.branchId());
        if (!access.has("stok.maliyet")) d = new Depot(d.id(), d.branchId(), d.branchName(), d.name(), d.main(), d.active(), d.products(), null, d.users());
        return new Detail(d, jdbc.sql("select p.id as product_id, p.sku, p.name, p.unit, s.qty from warehouse_stock s join product p on p.id = s.product_id where s.warehouse_id = :id and s.qty <> 0 order by tr_norm(p.name) limit 1000")
                .param("id", id).query(Line.class).list(), jdbc.sql("select id from app_user where warehouse_id = :id").param("id", id).query(Long.class).list());
    }

    @PostMapping
    Detail create(@Valid @RequestBody Input in) {
        features.require(Features.DEPO);
        Long branch = in.branchId() != null ? in.branchId() : BranchScope.active() != null ? BranchScope.active() : jdbc.sql("select min(id) from branch").query(Long.class).single();
        BranchScope.guard(branch);
        unique(branch, in.name(), 0);
        return get(jdbc.sql("insert into warehouse (branch_id, name) values (:b, :n) returning id").param("b", branch).param("n", in.name().trim()).query(Long.class).single());
    }

    /** Ad ve etkinlik değişir. Ana depo ve içinde ürün olan depo kapatılamaz (önce ürünler başka depoya aktarılır). */
    @PutMapping("/{id}")
    Detail update(@PathVariable Long id, @Valid @RequestBody Input in) {
        Detail d = get(id);
        boolean active = in.active() == null || in.active();
        if (!active && d.depot().main()) throw ApiException.rule("Şubenin ana deposu kapatılamaz");
        if (!active && d.depot().products() > 0) throw ApiException.rule("Depoda ürün var. Önce ürünleri başka depoya aktarın");
        unique(d.depot().branchId(), in.name(), id);
        jdbc.sql("update warehouse set name = :n, active = :a where id = :id").param("n", in.name().trim()).param("a", active).param("id", id).update();
        if (!active) jdbc.sql("update app_user set warehouse_id = null where warehouse_id = :id").param("id", id).update();
        return get(id);
    }

    private void unique(Long branch, String name, long except) {
        if (jdbc.sql("select count(*) from warehouse where branch_id = :b and lower(name) = lower(:n) and id <> :x").param("b", branch).param("n", name.trim()).param("x", except).query(Long.class).single() > 0)
            throw ApiException.rule("Bu şubede aynı adlı depo var");
    }

    /** Bu depodan çalışan kullanıcılar: onların yaptığı giriş ve çıkış önce bu depoya işlenir. Yalnız yönetici belirler. */
    @PutMapping("/{id}/users")
    Detail users(@PathVariable Long id, @Valid @RequestBody Users in) {
        if (currentUser.get().getRole() != AppUser.Role.ADMIN) throw ApiException.forbidden();
        get(id);
        jdbc.sql("update app_user set warehouse_id = null where warehouse_id = :id").param("id", id).update();
        if (!in.userIds().isEmpty()) jdbc.sql("update app_user set warehouse_id = :id where id in (:u)").param("id", id).param("u", in.userIds()).update();
        return get(id);
    }

    @GetMapping("/users")
    @Transactional(readOnly = true)
    List<UserOption> userOptions() {
        features.require(Features.DEPO);
        return jdbc.sql("select id, full_name as name, warehouse_id from app_user where active order by full_name").query(UserOption.class).list();
    }

    /** Ürünün depolara dağılımı (etkin depolar ve içinde miktar kalanlar). */
    @GetMapping("/product/{productId}")
    @Transactional(readOnly = true)
    List<Share> product(@PathVariable Long productId) {
        features.require(Features.DEPO);
        return jdbc.sql("""
                select w.id as warehouse_id, case when (select count(*) from branch) > 1 then b.name || ', ' else '' end || w.name as name, coalesce(s.qty, 0) as qty
                from warehouse w join branch b on b.id = w.branch_id left join warehouse_stock s on s.warehouse_id = w.id and s.product_id = :p
                where (w.active or coalesce(s.qty, 0) <> 0) and (:all or w.branch_id in (:branches)) order by b.id, w.main desc, w.name
                """).param("p", productId).param("all", BranchScope.all()).param("branches", BranchScope.ids()).query(Share.class).list();
    }

    @PostMapping("/transfer")
    List<Share> transfer(@Valid @RequestBody Transfer in) {
        features.require(Features.DEPO);
        stock.moveBetween(in.productId(), in.fromId(), in.toId(), in.qty(), in.note());
        return product(in.productId());
    }

    @PostMapping("/count")
    List<Share> count(@Valid @RequestBody Count in) {
        features.require(Features.DEPO);
        stock.countIn(in.productId(), in.warehouseId(), in.counted(), in.note());
        return product(in.productId());
    }
}
