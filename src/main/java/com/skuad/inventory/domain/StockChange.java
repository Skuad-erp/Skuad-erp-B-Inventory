package com.skuad.inventory.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SourceType;
import org.hibernate.type.SqlTypes;

/**
 * 주문 단위 재고 변경 기록 (FR-IF-01). (주문번호, 처리 종류)가 멱등 키다(D-17, uk_stock_change_order).
 * 같은 키의 재요청은 이 기록으로 처음 결과를 다시 만들어 돌려준다.
 */
@Entity
@Table(name = "stock_change")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StockChange {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(nullable = false, updatable = false)
    private StockChangeType changeType;

    @Column(nullable = false, length = 40, updatable = false)
    private String orderNo;

    @Column(nullable = false, length = 20, updatable = false)
    private String warehouseCode;

    /** SO 출고의 수령 지점 코드. 나머지 처리 종류는 null */
    @Column(name = "destination_code", length = 20, updatable = false)
    private String destinationCode;

    @Column(nullable = false, updatable = false)
    private LocalDate businessDate;

    @Column(name = "actor_employee_no", nullable = false, length = 32, updatable = false)
    private String actorEmployeeNo;

    @Column(nullable = false, length = 50, updatable = false)
    private String actorName;

    @Column(nullable = false, length = 30, updatable = false)
    private String callerService;

    @CreationTimestamp(source = SourceType.DB)
    @Column(nullable = false, updatable = false)
    private Instant processedAt;

    @ElementCollection
    @CollectionTable(name = "stock_change_line", joinColumns = @JoinColumn(name = "stock_change_id"))
    @OrderBy("lineNo ASC")
    private List<StockChangeLine> lines = new ArrayList<>();

    public static StockChange create(StockChangeType changeType, String orderNo, String warehouseCode,
                                     String destinationCode, LocalDate businessDate,
                                     String actorEmployeeNo, String actorName) {
        StockChange change = new StockChange();
        change.changeType = changeType;
        change.orderNo = orderNo;
        change.warehouseCode = warehouseCode;
        change.destinationCode = destinationCode;
        change.businessDate = businessDate;
        change.actorEmployeeNo = actorEmployeeNo;
        change.actorName = actorName;
        change.callerService = changeType.callerService();
        return change;
    }

    public void addLine(int lineNo, String sku, int quantity, Integer quantityAfter) {
        lines.add(new StockChangeLine(lineNo, sku, quantity, quantityAfter));
    }
}
