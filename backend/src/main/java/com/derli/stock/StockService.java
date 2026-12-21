package com.derli.stock;

import com.derli.common.ApiException;
import com.derli.security.CurrentUser;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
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
        shift(p, to, qty);
        write(p, StockMove.Type.TRANSFER, qty.negate(), p.getAvgCost(), null, note, from);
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
        em.createNativeQuery("insert into branch_stock (product_id, branch_id, qty) values (:p, :b, :q) on conflict (product_id, branch_id) do update set qty = branch_stock.qty + excluded.qty")
                .setParameter("p", p.getId()).setParameter("b", branch).setParameter("q", delta).executeUpdate();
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
