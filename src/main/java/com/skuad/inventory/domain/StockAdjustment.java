package com.skuad.inventory.domain;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SourceType;
import org.hibernate.type.SqlTypes;

/**
 * 재고 조정 기록 (FR-AD-01~05). 조정마다 1건, 수정·취소하지 않는다(FR-AD-05, 잘못된 조정은 역방향 조정으로 보정).
 * 실사 보정에서 변동이 0이면 "실사 일치"로 이 기록만 남고 이동 원장은 없다(D-12)
 */
@Entity
@Immutable
@Table(name = "stock_adjustment")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StockAdjustment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** ADJ-2026-0001 (D-13) */
    @Column(nullable = false, length = 20)
    private String adjustmentNo;

    @Column(nullable = false)
    private Long warehouseId;

    @Column(nullable = false, length = 50)
    private String sku;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(nullable = false)
    private AdjustType adjustType;

    /** 증가·감소 수량, 실사는 센 최종 수량 */
    @Column(name = "requested_qty", nullable = false)
    private int requestedQuantity;

    @Column(name = "before_qty", nullable = false)
    private int beforeQuantity;

    @Column(name = "after_qty", nullable = false)
    private int afterQuantity;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(nullable = false)
    private AdjustReason reason;

    @Column(length = 500)
    private String memo;

    @Column(name = "actor_employee_no", nullable = false, length = 32)
    private String actorEmployeeNo;

    @Column(nullable = false, length = 50)
    private String actorName;

    @CreationTimestamp(source = SourceType.DB)
    @Column(nullable = false)
    private Instant createdAt;

    public static StockAdjustment create(String adjustmentNo, Long warehouseId, String sku, AdjustType adjustType,
                                         int requestedQuantity, int beforeQuantity, int afterQuantity, AdjustReason reason,
                                         String memo, String actorEmployeeNo, String actorName) {
        StockAdjustment adjustment = new StockAdjustment();
        adjustment.adjustmentNo = adjustmentNo;
        adjustment.warehouseId = warehouseId;
        adjustment.sku = sku;
        adjustment.adjustType = adjustType;
        adjustment.requestedQuantity = requestedQuantity;
        adjustment.beforeQuantity = beforeQuantity;
        adjustment.afterQuantity = afterQuantity;
        adjustment.reason = reason;
        adjustment.memo = memo;
        adjustment.actorEmployeeNo = actorEmployeeNo;
        adjustment.actorName = actorName;
        return adjustment;
    }

    /** 변동량(처리 후 − 처리 전). 0이면 이동 원장이 없다 */
    public int delta() {
        return afterQuantity - beforeQuantity;
    }

    /** 실사 일치: 실사 보정인데 수량이 그대로(FR-AD-03 일치율의 분자) */
    public boolean isStocktakeMatched() {
        return adjustType == AdjustType.STOCKTAKE && afterQuantity == beforeQuantity;
    }
}
