package com.derli.stock;

import com.derli.common.ApiException;
import com.derli.security.CurrentUser;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stok miktarını ve maliyetini değiştirebilen tek sınıf. Her değişiklik bir hareket kaydı bırakır.
 * Toplam üründe (stockQty), şubelere dağılımı branch_stock'ta durur; her hareket seçili şubeye işlenir. Ortalama maliyet şirket genelidir.
 */
@Service
@Transactional
@RequiredArgsConstructor
public class StockService {
    private final StockMoveRepository moves;
    private final EntityManager em;
    private final CurrentUser currentUser;
    private final com.derli.settings.Modules modules;

    /**
     * Stoğu tutulan kalem mi? Hizmet türü kalemde (product.tracked kapalı) ve Stok modülü kapalı firmada stok hareketi yazılmaz:
     * giriş ve çıkış hiçbir şey yapmaz, çıkış maliyeti kalemin kayıtlı ortalama maliyetidir (hizmette sıfır).
     */
    private boolean tracks(Product p) {
        return p.isTracked() && modules.has(com.derli.settings.Modules.STOK);
    }

    public void receive(Long productId, BigDecimal qty, BigDecimal unitCost, String note) {
        add(lock(productId), StockMove.Type.PURCHASE, qty, unitCost, null, note);
    }

    public void receive(Long productId, BigDecimal qty, BigDecimal unitCost, String reference, String note) {
        add(lock(productId), StockMove.Type.PURCHASE, qty, unitCost, reference, note);
    }

    /** Alışı geri alır: giren miktar ve değeri düşer, ortalama maliyet alış yapılmamış haline döner. */
    public void undoReceive(Long productId, BigDecimal qty, BigDecimal unitCost, String reference) {
        Product p = lock(productId);
        if (!tracks(p)) return;
        BigDecimal left = p.getStockQty().subtract(qty);
        if (here(p, branch()).compareTo(qty) < 0) left = BigDecimal.ONE.negate();
        if (left.signum() < 0) throw ApiException.rule("%s bu alıştan sonra kullanılmış, stokta %s kaldı. Alış iptal edilemez.".formatted(p.getName(), plain(p.getStockQty())));
        if (left.signum() > 0) {
            BigDecimal value = p.getStockQty().multiply(p.getAvgCost()).subtract(qty.multiply(unitCost));
            p.setAvgCost(value.signum() < 0 ? BigDecimal.ZERO : value.divide(left, 4, java.math.RoundingMode.HALF_UP));
        }
        p.setStockQty(left);
        shift(p, branch(), qty.negate());
        write(p, StockMove.Type.PURCHASE, qty.negate(), unitCost, reference, "Alış iptali");
    }

    /** Stoktan düşer ve çıkış maliyetini döner. Stok eksiye düşemez. */
    public BigDecimal issue(Long productId, BigDecimal qty, StockMove.Type type, String reference) {
        Product p = lock(productId);
        if (!tracks(p)) return p.getAvgCost();
        BigDecimal here = here(p, branch());
        if (here.compareTo(qty) < 0)
            throw ApiException.rule("%s için stok yetersiz: mevcut %s, istenen %s%s".formatted(p.getName(), plain(here), plain(qty),
                    p.getStockQty().compareTo(here) > 0 ? ". Diğer şubelerde %s var, şubeler arası transfer yapabilirsiniz".formatted(plain(p.getStockQty().subtract(here))) : ""));
        p.setStockQty(p.getStockQty().subtract(qty));
        shift(p, branch(), qty.negate());
        write(p, type, qty.negate(), p.getAvgCost(), reference, null);
        return p.getAvgCost();
    }

    /** Çıkışı geri alır; parça çıktığı maliyetle döner. */
    public void giveBack(Long productId, BigDecimal qty, BigDecimal unitCost, String reference) {
        add(lock(productId), StockMove.Type.RETURN, qty, unitCost, reference, null);
    }

    /** Sayım: stok sayılan değere eşitlenir, ortalama maliyet değişmez. */
    public void count(Long productId, BigDecimal counted, String note) {
        Product p = lock(productId);
        if (!tracks(p)) throw ApiException.rule(p.getName() + " için stok tutulmuyor, sayım yapılamaz");
        // Sayım seçili şubenin rafını sayar; toplam fark kadar değişir
        BigDecimal diff = counted.subtract(here(p, branch()));
        if (diff.signum() == 0) return;
        p.setStockQty(p.getStockQty().add(diff));
        shift(p, branch(), diff);
        write(p, StockMove.Type.COUNT, diff, p.getAvgCost(), null, note);
    }

    private void add(Product p, StockMove.Type type, BigDecimal qty, BigDecimal unitCost, String ref, String note) {
        if (!tracks(p)) return;
        p.setAvgCost(AverageCost.afterReceipt(p.getStockQty(), p.getAvgCost(), qty, unitCost));
        p.setStockQty(p.getStockQty().add(qty));
        shift(p, branch(), qty);
        write(p, type, qty, unitCost, ref, note);
    }

    /** Şubeler arası transfer: toplam ve maliyet değişmez, iki şubeye birer hareket yazılır. */
    public void transfer(Long productId, long from, long to, BigDecimal qty, String note) {
        if (from == to) throw ApiException.rule("Gönderen ve alan şube aynı olamaz");
        Product p = lock(productId);
        if (!tracks(p)) throw ApiException.rule(p.getName() + " için stok tutulmuyor, transfer yapılamaz");
        BigDecimal here = here(p, from);
        if (here.compareTo(qty) < 0) throw ApiException.rule("%s için gönderen şubede stok yetersiz: mevcut %s, istenen %s".formatted(p.getName(), plain(here), plain(qty)));
        shift(p, from, qty.negate());
        write(p, StockMove.Type.TRANSFER, qty.negate(), p.getAvgCost(), null, note, from);
        shift(p, to, qty);
        write(p, StockMove.Type.TRANSFER, qty, p.getAvgCost(), null, note, to);
    }

    /** İşlemin şubesi: seçili şube, istek dışında ilk şube. */
    private long branch() {
        Long active = com.derli.common.BranchScope.active();
        return active != null ? active : ((Number) em.createNativeQuery("select min(id) from branch").getSingleResult()).longValue();
    }

    private BigDecimal here(Product p, long branch) {
        var rows = em.createNativeQuery("select qty from branch_stock where product_id = :p and branch_id = :b").setParameter("p", p.getId()).setParameter("b", branch).getResultList();
        return rows.isEmpty() ? BigDecimal.ZERO : (BigDecimal) rows.get(0);
    }

    private void shift(Product p, long branch, BigDecimal delta) {
        shift(p, branch, delta, null);
    }

    /** Şube stoğunu ve o şubenin depolarını birlikte değiştirir; depo verilmezse kullanıcının deposu, o da yoksa şubenin ana deposu kullanılır. */
    private void shift(Product p, long branch, BigDecimal delta, Long warehouse) {
        em.createNativeQuery("insert into branch_stock (product_id, branch_id, qty) values (:p, :b, :q) on conflict (product_id, branch_id) do update set qty = branch_stock.qty + excluded.qty")
                .setParameter("p", p.getId()).setParameter("b", branch).setParameter("q", delta).executeUpdate();
        touched.set(place(p.getId(), branch, delta, warehouse));
    }

    /** Bu iş parçacığındaki son stok değişikliğinin işlendiği depo; hemen ardından yazılan hareket kaydına geçer. */
    private final ThreadLocal<Long> touched = new ThreadLocal<>();

    /**
     * Miktarı depolara işler. Giriş tek depoya yazılır. Çıkış önce tercih edilen depodan, yetmezse şubenin diğer depolarından düşülür
     * (şubede stok olduğu zaten denetlenmiştir); böylece depoların toplamı her zaman şube stoğuna eşit kalır.
     */
    private Long place(Long productId, long branch, BigDecimal delta, Long warehouse) {
        long first = warehouse != null ? warehouse : preferred(branch);
        if (delta.signum() >= 0) {
            put(productId, first, delta);
            return first;
        }
        BigDecimal need = delta.negate();
        List<Long> order = new java.util.ArrayList<>(List.of(first));
        if (warehouse == null)
            for (Object w : em.createNativeQuery("select id from warehouse where branch_id = :b and id <> :f order by main desc, id").setParameter("b", branch).setParameter("f", first).getResultList()) order.add(((Number) w).longValue());
        for (Long w : order) {
            BigDecimal take = need.min(in(productId, w).max(BigDecimal.ZERO));
            if (take.signum() > 0) put(productId, w, take.negate());
            need = need.subtract(take);
            if (need.signum() == 0) break;
        }
        // Depolarda görünenden fazlası isteniyorsa fark tercih edilen depoya yazılır; toplam yine şube stoğunu tutar
        if (need.signum() > 0) put(productId, first, need.negate());
        return first;
    }

    private void put(Long productId, long warehouse, BigDecimal delta) {
        em.createNativeQuery("insert into warehouse_stock (product_id, warehouse_id, qty) values (:p, :w, :q) on conflict (product_id, warehouse_id) do update set qty = warehouse_stock.qty + excluded.qty")
                .setParameter("p", productId).setParameter("w", warehouse).setParameter("q", delta).executeUpdate();
    }

    private BigDecimal in(Long productId, long warehouse) {
        var rows = em.createNativeQuery("select qty from warehouse_stock where product_id = :p and warehouse_id = :w").setParameter("p", productId).setParameter("w", warehouse).getResultList();
        return rows.isEmpty() ? BigDecimal.ZERO : (BigDecimal) rows.get(0);
    }

    /** İşlemi yapan kullanıcının bu şubedeki deposu; yoksa şubenin ana deposu (hiç yoksa açılır). */
    private long preferred(long branch) {
        var mine = em.createNativeQuery("select w.id from app_user u join warehouse w on w.id = u.warehouse_id where u.id = :u and w.branch_id = :b and w.active").setParameter("u", currentUser.get().getId()).setParameter("b", branch).getResultList();
        if (!mine.isEmpty()) return ((Number) mine.get(0)).longValue();
        var main = em.createNativeQuery("select id from warehouse where branch_id = :b order by main desc, id limit 1").setParameter("b", branch).getResultList();
        if (!main.isEmpty()) return ((Number) main.get(0)).longValue();
        return ((Number) em.createNativeQuery("insert into warehouse (branch_id, name, main) values (:b, 'Ana depo', true) returning id").setParameter("b", branch).getSingleResult()).longValue();
    }

    private String depotName(long warehouse) {
        return (String) em.createNativeQuery("select name from warehouse where id = :w").setParameter("w", warehouse).getSingleResult();
    }

    private long branchOf(long warehouse) {
        var rows = em.createNativeQuery("select branch_id from warehouse where id = :w").setParameter("w", warehouse).getResultList();
        if (rows.isEmpty()) throw ApiException.notFound("Depo");
        return ((Number) rows.get(0)).longValue();
    }

    /** Depo sayımı: yalnızca o deponun rafı sayılır; şube ve şirket toplamı fark kadar değişir, ortalama maliyet değişmez. */
    public void countIn(Long productId, long warehouse, BigDecimal counted, String note) {
        Product p = lock(productId);
        if (!tracks(p)) throw ApiException.rule(p.getName() + " için stok tutulmuyor, sayım yapılamaz");
        long branch = branchOf(warehouse);
        BigDecimal diff = counted.subtract(in(productId, warehouse));
        if (diff.signum() == 0) return;
        p.setStockQty(p.getStockQty().add(diff));
        shift(p, branch, diff, warehouse);
        write(p, StockMove.Type.COUNT, diff, p.getAvgCost(), null, note, branch);
    }

    /** Depolar arası transfer: toplam ve maliyet değişmez. Depolar ayrı şubelerdeyse şube stoğu da taşınır. */
    public void moveBetween(Long productId, long from, long to, BigDecimal qty, String note) {
        if (from == to) throw ApiException.rule("Gönderen ve alan depo aynı olamaz");
        Product p = lock(productId);
        if (!tracks(p)) throw ApiException.rule(p.getName() + " için stok tutulmuyor, transfer yapılamaz");
        BigDecimal have = in(productId, from);
        if (have.compareTo(qty) < 0) throw ApiException.rule("%s için gönderen depoda stok yetersiz: mevcut %s, istenen %s".formatted(p.getName(), plain(have), plain(qty)));
        long a = branchOf(from), b = branchOf(to);
        // Hareket geçmişinde hangi depodan hangisine gittiği okunur
        String path = depotName(from) + " → " + depotName(to) + (note == null || note.isBlank() ? "" : ", " + note.trim());
        shift(p, a, qty.negate(), from);
        write(p, StockMove.Type.TRANSFER, qty.negate(), p.getAvgCost(), null, path, a);
        shift(p, b, qty, to);
        write(p, StockMove.Type.TRANSFER, qty, p.getAvgCost(), null, path, b);
    }

    /** Üretim: bitmiş ürün verilen birim maliyetle stoğa girer (ortalama maliyet alıştaki gibi güncellenir). */
    public void produce(Long productId, BigDecimal qty, BigDecimal unitCost, String reference) {
        add(lock(productId), StockMove.Type.PRODUCTION, qty, unitCost, reference, null);
    }

    /** Üretimi geri alır: giren bitmiş ürün ve değeri düşer. */
    public void undoProduce(Long productId, BigDecimal qty, BigDecimal unitCost, String reference) {
        Product p = lock(productId);
        if (!tracks(p)) return;
        BigDecimal left = p.getStockQty().subtract(qty);
        if (left.signum() < 0 || here(p, branch()).compareTo(qty) < 0) throw ApiException.rule("%s üretildikten sonra kullanılmış ya da satılmış, stokta %s kaldı. Üretim geri alınamaz.".formatted(p.getName(), plain(p.getStockQty())));
        if (left.signum() > 0) {
            BigDecimal value = p.getStockQty().multiply(p.getAvgCost()).subtract(qty.multiply(unitCost));
            p.setAvgCost(value.signum() < 0 ? BigDecimal.ZERO : value.divide(left, 4, java.math.RoundingMode.HALF_UP));
        }
        p.setStockQty(left);
        shift(p, branch(), qty.negate());
        write(p, StockMove.Type.PRODUCTION, qty.negate(), unitCost, reference, "Üretim geri alındı");
    }

    /** Satırı kilitleyip güncel halini okur; eşzamanlı çıkışlar sıraya girer. */
    private Product lock(Long id) {
        Product p = em.find(Product.class, id);
        if (p == null) throw ApiException.notFound("Ürün");
        em.flush();
        em.refresh(p, LockModeType.PESSIMISTIC_WRITE);
        return p;
    }

    private void write(Product p, StockMove.Type type, BigDecimal qty, BigDecimal cost, String ref, String note) {
        write(p, type, qty, cost, ref, note, branch());
    }

    private void write(Product p, StockMove.Type type, BigDecimal qty, BigDecimal cost, String ref, String note, long branch) {
        StockMove m = new StockMove();
        m.setBranchId(branch);
        m.setWarehouseId(touched.get());
        m.setProduct(p);
        m.setType(type);
        m.setQty(qty);
        m.setUnitCost(cost);
        m.setBalanceAfter(p.getStockQty());
        m.setReference(ref);
        m.setNote(note);
        m.setCreatedAt(Instant.now());
        m.setCreatedBy(currentUser.get().getUsername());
        moves.save(m);
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
