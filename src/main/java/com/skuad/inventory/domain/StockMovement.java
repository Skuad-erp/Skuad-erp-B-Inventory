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
 * 재고 이동 원장 (FR-MV-01·02). 수정·삭제하지 않는다(append-only, DB 트리거가 막음).
 * @Immutable: Hibernate도 이 엔티티를 UPDATE하지 않는다.
 */
@Entity
@Immutable
@Table(name = "stock_movement")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StockMovement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long warehouseId;

    @Column(nullable = false, length = 50)
    private String sku;

    /** 변동량: 입고·도착은 +, 출고·현장 사용은 - (0은 기록하지 않음) */
    @Column(nullable = false)
    private int delta;

    @Column(name = "qty_after", nullable = false)
    private int quantityAfter;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(nullable = false)
    private MovementType movementType;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(nullable = false)
    private MovementReason reason;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(nullable = false)
    private MovementSource sourceType;

    @Column(length = 40)
    private String sourceNo;

    private Long stockChangeId;

    private Long adjustmentId;

    private Long usageId;

    @Column(length = 500)
    private String memo;

    @Column(name = "actor_employee_no", nullable = false, length = 32)
    private String actorEmployeeNo;

    @Column(nullable = false, length = 50)
    private String actorName;

    @CreationTimestamp(source = SourceType.DB)
    @Column(nullable = false)
    private Instant occurredAt;

    /** 현장 사용 출고 원장(FR-US-01·FR-MV-01). 유형 FIELD_USE, 사유 = 사용 사유, 출처 = 현장 사용 번호, 메모·실행자는 사용 기록 그대로 */
    public static StockMovement ofUsage(StockUsage usage) {
        StockMovement movement = new StockMovement();
        movement.warehouseId = usage.getWarehouseId();
        movement.sku = usage.getSku();
        movement.delta = -usage.getQuantity();
        movement.quantityAfter = usage.getAfterQuantity();
        movement.movementType = MovementType.FIELD_USE;
        movement.reason = MovementReason.valueOf(usage.getReason().name());
        movement.sourceType = MovementSource.USE;
        movement.sourceNo = usage.getUsageNo();
        movement.usageId = usage.getId();
        movement.memo = usage.getMemo();
        movement.actorEmployeeNo = usage.getActorEmployeeNo();
        movement.actorName = usage.getActorName();
        return movement;
    }

    /** 재고 직접 조정으로 수량이 바뀐 원장(FR-AD-02). 유형 ADJUST, 사유 = 조정 사유, 출처 = 조정번호, 메모·실행자는 조정 기록 그대로 */
    public static StockMovement ofAdjustment(StockAdjustment adjustment) {
        StockMovement movement = new StockMovement();
        movement.warehouseId = adjustment.getWarehouseId();
        movement.sku = adjustment.getSku();
        movement.delta = adjustment.delta();
        movement.quantityAfter = adjustment.getAfterQuantity();
        movement.movementType = MovementType.ADJUST;
        movement.reason = MovementReason.valueOf(adjustment.getReason().name());
        movement.sourceType = MovementSource.ADJ;
        movement.sourceNo = adjustment.getAdjustmentNo();
        movement.adjustmentId = adjustment.getId();
        movement.memo = adjustment.getMemo();
        movement.actorEmployeeNo = adjustment.getActorEmployeeNo();
        movement.actorName = adjustment.getActorName();
        return movement;
    }

    /** 주문 재고 변경(PO 입고·SO 출고·SO 도착)으로 수량이 바뀐 라인 하나의 원장 */
    public static StockMovement ofStockChange(StockChange change, Long warehouseId, String sku,
                                              int delta, int quantityAfter) {
        StockMovement movement = new StockMovement();
        movement.warehouseId = warehouseId;
        movement.sku = sku;
        movement.delta = delta;
        movement.quantityAfter = quantityAfter;
        movement.movementType = (delta > 0) ? MovementType.INBOUND : MovementType.OUTBOUND;
        movement.reason = switch (change.getChangeType()) {
            case PO_RECEIVE -> MovementReason.PO_RECEIPT;
            case SO_SHIP -> MovementReason.SO_SHIPMENT;
            case SO_ARRIVE -> MovementReason.SO_ARRIVAL;
        };
        movement.sourceType = (change.getChangeType() == StockChangeType.PO_RECEIVE) ? MovementSource.PO : MovementSource.SO;
        movement.sourceNo = change.getOrderNo();
        movement.stockChangeId = change.getId();
        movement.actorEmployeeNo = change.getActorEmployeeNo();
        movement.actorName = change.getActorName();
        return movement;
    }
}
