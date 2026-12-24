package com.derli.service;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface TicketRepository extends JpaRepository<Ticket, Long> {
    /** technicianId 0 değilse yalnızca o teknisyenin ve henüz atanmamış kayıtlar gelir. */
    @EntityGraph(attributePaths = {"customer", "device", "technician"})
    @Query("""
            select t from Ticket t left join t.technician tech left join t.device d
            where (:customerId = 0 or t.customer.id = :customerId)
              and (:deviceId = 0 or d.id = :deviceId)
              and (:technicianId = 0 or tech.id = :technicianId or tech.id is null)
            order by t.id desc limit 500
            """)
    List<Ticket> list(long customerId, long deviceId, long technicianId);

    List<Ticket> findByDeviceIdAndTypeAndStatusNot(Long deviceId, Ticket.Type type, Ticket.Status status);

    /** Tamamlanmış, faturalanmamış ve kapsam dışı ücretli kalemi olan kayıtlar. */
    @Query(value = """
            select t.id from ticket t where t.status = 'COMPLETED' and t.invoice_id is null and not t.closed_unbilled and (
              (not t.labor_covered and t.labor_fee > 0) or
              (not t.labor_covered and t.labor_fee is null and t.labor_rate > 0 and exists (select 1 from work_log w where w.ticket_id = t.id)) or
              (not t.parts_covered and exists (select 1 from ticket_part p where p.ticket_id = t.id and p.unit_price > 0)))
            """, nativeQuery = true)
    Set<Long> idsToInvoice();

    /** Bir ziyaretin kayıtları tek faturada toplanabildiği için bir faturaya birden çok kayıt bağlı olabilir. */
    List<Ticket> findAllByInvoiceId(Long invoiceId);
}
