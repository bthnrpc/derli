package com.derli.cheque;

import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ChequeRepository extends JpaRepository<Cheque, Long> {
    @EntityGraph(attributePaths = "customer")
    @Query("select c from Cheque c where (:customerId = 0 or c.customer.id = :customerId) order by c.dueOn, c.id")
    List<Cheque> list(long customerId);
}
