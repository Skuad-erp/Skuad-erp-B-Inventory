package com.skuad.inventory.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.skuad.inventory.domain.Stock;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StockRepository extends JpaRepository<Stock, Long> {

    List<Stock> findByWarehouseIdAndSkuIn(Long warehouseId, Collection<String> skus);

    /** ST-API-04·05: (창고, SKU) 재고 행 */
    Optional<Stock> findByWarehouseIdAndSku(Long warehouseId, String sku);

    /**
     * ST-API-05 창고별 안전재고 수정(FR-ST-06). null이면 창고별 값을 지우고 부품 기본값 사용.
     * 재고 수량이 아니므로 version을 올리지 않는다(DEC-110: 올리면 같은 행을 조정하던 사람이 괜히 409를 받음).
     * 엔티티 저장(@Version이 자동으로 올림) 대신 이 UPDATE 한 줄로 바꾼다
     */
    @Modifying
    @Query(value = "UPDATE stock SET safety_stock = :safetyStock, updated_at = now() WHERE id = :id", nativeQuery = true)
    int updateSafetyStock(@Param("id") Long id, @Param("safetyStock") Integer safetyStock);

    /**
     * AD-API-01 조정 반영: 현재고·최근 조정 일시를 정하고 version을 항상 1 올린다(수량이 그대로인 실사 일치도).
     * → 응답을 못 받은 화면이 같은 version으로 다시 보내면 409가 나서 같은 조정이 두 번 반영되지 않는다.
     * 변경 감지(엔티티 수정)에 맡기면 값이 같을 때 UPDATE가 안 나가 version이 안 오를 수 있어 직접 쓴다.
     * 호출 전에 행을 잠그고 version을 확인했다(WHERE version은 한 번 더 막는 장치). 영속성 컨텍스트를 비워 이후 조회가 새 값을 보게 한다
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE stock SET current_qty = :quantity, last_adjusted_at = :adjustedAt, version = version + 1, updated_at = now()
            WHERE id = :id AND version = :version""", nativeQuery = true)
    int applyAdjustment(@Param("id") Long id, @Param("version") long version, @Param("quantity") int quantity,
                        @Param("adjustedAt") Instant adjustedAt);

    /** WH-API-05: 현재고가 1 이상인 재고 행이 있나(FR-WH-04 비활성화 조건) */
    boolean existsByWarehouseIdAndCurrentQuantityGreaterThan(Long warehouseId, int quantity);

    /**
     * 재고 변경용: 행을 SKU 오름차순으로 잠근다(SELECT ... FOR UPDATE).
     * 모든 요청이 같은 순서로 잠그므로 두 요청이 서로의 잠금을 기다리는 데드락이 생기지 않는다(FR-IF-01).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Stock s where s.warehouseId = :warehouseId and s.sku in :skus order by s.sku") // 데드락 방지
    List<Stock> findForUpdate(@Param("warehouseId") Long warehouseId, @Param("skus") Collection<String> skus);

    /**
     * 가산할 재고 행이 없으면 현재고 0으로 만든다(창고별 안전재고는 비움 → 부품 기본값, D-21).
     * 같은 행을 동시에 만들려는 요청이 있어도 ON CONFLICT DO NOTHING이라 한쪽만 만들고 오류가 나지 않는다.
     */
    @Modifying // 조회가 아닌 INSERT, UPDATE를 하는 쿼리
    @Query(value = "INSERT INTO stock (warehouse_id, sku) VALUES (:warehouseId, :sku) ON CONFLICT (warehouse_id, sku) DO NOTHING",
            nativeQuery = true)
    int insertIfAbsent(@Param("warehouseId") Long warehouseId, @Param("sku") String sku);
}
