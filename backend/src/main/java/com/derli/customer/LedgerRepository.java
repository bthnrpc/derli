package com.derli.customer;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LedgerRepository extends JpaRepository<LedgerEntry, Long> {
    List<LedgerEntry> findByCustomerIdOrderById(Long customerId);

    /** Hesap hareketleri tarih sırasıyla; aynı gündekiler yazılış sırasıyla. Geçmiş tarihli devir ve aktarılan belgeler yerine oturur. */
    List<LedgerEntry> findByCustomerIdOrderByEntryDateAscIdAsc(Long customerId);
}
