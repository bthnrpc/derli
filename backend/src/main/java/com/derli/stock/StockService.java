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

/** Stok miktarını ve maliyetini değiştirebilen tek sınıf. Her değişiklik bir hareket kaydı bırakır. */
@Service
@Transactional
@RequiredArgsConstructor
public class StockService {
    private final StockMoveRepository moves;
    private final EntityManager em;
    private final CurrentUser currentUser;

    public void receive(Long productId, BigDecimal qty, BigDecimal unitCost, String note) {
        add(lock(productId), StockMove.Type.PURCHASE, qty, unitCost, null, note);
    }

    /** Stoktan düşer ve çıkış maliyetini döner. Stok eksiye düşemez. */
    public BigDecimal issue(Long productId, BigDecimal qty, StockMove.Type type, String reference) {
        Product p = lock(productId);
        if (p.getStockQty().compareTo(qty) < 0)
            throw ApiException.rule("%s için stok yetersiz: mevcut %s, istenen %s".formatted(
                    p.getName(), plain(p.getStockQty()), plain(qty)));
        p.setStockQty(p.getStockQty().subtract(qty));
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
        BigDecimal diff = counted.subtract(p.getStockQty());
        if (diff.signum() == 0) return;
        p.setStockQty(counted);
        write(p, StockMove.Type.COUNT, diff, p.getAvgCost(), null, note);
    }

    private void add(Product p, StockMove.Type type, BigDecimal qty, BigDecimal unitCost, String ref, String note) {
        p.setAvgCost(AverageCost.afterReceipt(p.getStockQty(), p.getAvgCost(), qty, unitCost));
        p.setStockQty(p.getStockQty().add(qty));
        write(p, type, qty, unitCost, ref, note);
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
        StockMove m = new StockMove();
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
