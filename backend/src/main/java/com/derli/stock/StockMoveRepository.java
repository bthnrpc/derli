package com.derli.stock;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StockMoveRepository extends JpaRepository<StockMove, Long> {
    List<StockMove> findTop100ByProductIdOrderByIdDesc(Long productId);
}
