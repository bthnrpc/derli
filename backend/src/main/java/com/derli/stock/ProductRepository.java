package com.derli.stock;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ProductRepository extends JpaRepository<Product, Long> {
    @Query(value = """
            select * from product p
            where tr_norm(concat_ws(' ', p.sku, p.name)) like '%' || tr_norm(cast(:q as text)) || '%'
            order by p.active desc, tr_norm(p.name) limit 300
            """, nativeQuery = true)
    List<Product> search(String q);
}
