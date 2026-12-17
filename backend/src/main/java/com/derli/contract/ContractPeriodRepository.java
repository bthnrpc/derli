package com.derli.contract;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ContractPeriodRepository extends JpaRepository<ContractPeriod, Long> {
    Optional<ContractPeriod> findTopByContractIdAndCancelledFalseOrderByPeriodDesc(Long contractId);
    List<ContractPeriod> findByCancelledFalse();
    Optional<ContractPeriod> findByInvoiceIdAndCancelledFalse(Long invoiceId);
}
