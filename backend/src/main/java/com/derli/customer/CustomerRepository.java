package com.derli.customer;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CustomerRepository extends JpaRepository<Customer, Long> {
    @Query(value = """
            select * from customer c
            where tr_norm(concat_ws(' ', c.title, c.phone, c.tax_no, c.city)) like '%' || tr_norm(cast(:q as text)) || '%'
            order by c.active desc, tr_norm(c.title) limit 20000
            """, nativeQuery = true)
    List<Customer> search(String q);
}
