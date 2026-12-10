package com.skuad.inventory.repository;

import java.util.Optional;

import com.skuad.inventory.domain.StockChange;
import com.skuad.inventory.domain.StockChangeType;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StockChangeRepository extends JpaRepository<StockChange, Long> {

    Optional<StockChange> findByOrderNoAndChangeType(String orderNo, StockChangeType changeType);
}
