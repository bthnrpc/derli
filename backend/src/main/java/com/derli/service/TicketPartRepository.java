package com.derli.service;

import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TicketPartRepository extends JpaRepository<TicketPart, Long> {
    @EntityGraph(attributePaths = "product")
    List<TicketPart> findByTicketIdOrderById(Long ticketId);
    boolean existsByTicketId(Long ticketId);
}
