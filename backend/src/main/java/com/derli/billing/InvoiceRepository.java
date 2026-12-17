package com.derli.billing;

import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface InvoiceRepository extends JpaRepository<Invoice, Long> {
    @EntityGraph(attributePaths = "customer")
    @Query("select i from Invoice i where (:customerId = 0 or i.customer.id = :customerId) order by i.id desc limit 2000")
    List<Invoice> list(long customerId);
}
