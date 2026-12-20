package com.derli.device;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface DeviceRepository extends JpaRepository<Device, Long> {
    @Query(value = """
            select d.* from device d join customer c on c.id = d.customer_id
            where (:customerId = 0 or d.customer_id = :customerId)
              and tr_norm(concat_ws(' ', d.brand, d.model, d.serial_no, d.location, c.title)) like '%' || tr_norm(cast(:q as text)) || '%'
            order by d.active desc, tr_norm(c.title), d.id limit 20000
            """, nativeQuery = true)
    List<Device> search(String q, long customerId);
}
