package com.skuad.inventory.repository;

import java.util.Optional;

import com.skuad.inventory.domain.StockAdjustment;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StockAdjustmentRepository extends JpaRepository<StockAdjustment, Long> {

    /** AD-API-02 조정 결과 조회 */
    Optional<StockAdjustment> findByAdjustmentNo(String adjustmentNo);
}
