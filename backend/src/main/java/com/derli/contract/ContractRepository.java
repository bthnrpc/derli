package com.derli.contract;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ContractRepository extends JpaRepository<Contract, Long> {
    @EntityGraph(attributePaths = {"device", "device.customer"})
    @Query("select c from Contract c where (:customerId = 0 or c.device.customer.id = :customerId) order by c.active desc, c.endOn")
    List<Contract> list(long customerId);

    @Query("select c from Contract c where c.device.id = :deviceId and c.active and :day between c.startOn and c.endOn")
    Optional<Contract> findCovering(Long deviceId, LocalDate day);
}
