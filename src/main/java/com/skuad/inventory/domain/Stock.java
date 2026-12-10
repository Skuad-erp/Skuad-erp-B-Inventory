package com.skuad.inventory.domain;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.SourceType;
import org.hibernate.annotations.UpdateTimestamp;

/**
 * (창고, 부품)당 재고 1행 (COM-02). 현재고 = 가용재고이며 예약량은 두지 않는다(D-18).
 * 창고·부품은 id·SKU로만 들고 있다(같은 DB라 FK가 존재를 보장). 지금은 조회만 하고, 수량 변경은 재고 변경 이슈에서 메서드를 더한다.
 */
@Entity
@Table(name = "stock")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Stock {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private Long warehouseId;

    @Column(nullable = false, length = 50, updatable = false)
    private String sku;

    @Column(name = "current_qty", nullable = false)
    private int currentQuantity;

    /** 창고별 안전재고. null이면 부품 기본 안전재고를 쓴다(D-21) */
    private Integer safetyStock;

    @Column(length = 20)
    private String location;

    /** 직접 조정·실사 때만 갱신 (FR-ST-01 최근 조정 일시) */
    private Instant lastAdjustedAt;

    /** 조정·입출고 모두 올린다 (FR-AD-04) */
    @Version
    private long version;

    @CreationTimestamp(source = SourceType.DB)
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp(source = SourceType.DB)
    @Column(nullable = false)
    private Instant updatedAt;

    /** 입고·도착으로 현재고를 늘린다. 반환값은 처리 후 현재고. int 범위를 넘으면 ArithmeticException */
    public int increase(int quantity) {
        currentQuantity = Math.addExact(currentQuantity, quantity);
        return currentQuantity;
    }

    /** 출고로 현재고를 줄인다. 부족 여부는 호출 전에 확인한다(DB 제약 ck_stock_current가 음수를 한 번 더 막음) */
    public int decrease(int quantity) {
        currentQuantity -= quantity;
        return currentQuantity;
    }

    /** 적용 안전재고: 창고별 값이 있으면 그 값, 없으면 부품 기본값 */
    public int appliedSafetyStock(int itemDefaultSafetyStock) {
        return (safetyStock != null) ? safetyStock : itemDefaultSafetyStock;
    }

    public SafetyStockSource safetyStockSource() {
        return (safetyStock != null) ? SafetyStockSource.WAREHOUSE : SafetyStockSource.ITEM_DEFAULT;
    }
}
