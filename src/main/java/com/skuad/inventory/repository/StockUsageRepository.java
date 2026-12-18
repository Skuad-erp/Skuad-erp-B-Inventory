package com.skuad.inventory.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.skuad.inventory.domain.StockUsage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StockUsageRepository extends JpaRepository<StockUsage, Long> {

    /** 같은 requestId 재요청 확인(DEC-95 D-2) */
    Optional<StockUsage> findByRequestId(UUID requestId);

    /** 다음 재시도 시각이 지난 보류 자동 발주(오래 기다린 순). 부분 인덱스 idx_usage_replenish를 탄다 */
    @Query(value = """
            SELECT id FROM stock_usage
            WHERE replenish_status = 'PENDING' AND replenish_next_at <= :now
            ORDER BY replenish_next_at, id LIMIT :limit""", nativeQuery = true)
    List<Long> findDueReplenishIds(@Param("now") Instant now, @Param("limit") int limit);
}
