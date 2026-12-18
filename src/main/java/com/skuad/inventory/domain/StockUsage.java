package com.skuad.inventory.domain;

import java.time.Instant;
import java.util.UUID;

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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SourceType;
import org.hibernate.type.SqlTypes;

/**
 * 현장 사용 출고 1건 (US-API-01, FR-US-01~03). 출고 부분(수량·사유·전후 수량·실행자)은 바꾸지 않고,
 * 자동 발주 부분(replenish*)만 SO-API-12 결과에 따라 바뀐다. 재시도 본문은 이 행에서 다시 만들어 항상 처음과 같다(DEC-92·114)
 */
@Entity
@Table(name = "stock_usage")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StockUsage {

    /** 보류 뒤 주기 재시도 최대 횟수(DEC-92: 5분마다 최대 12회) */
    public static final int MAX_RETRIES = 12;
    /** 재시도 간격(DEC-92: 5분) */
    public static final long RETRY_INTERVAL_SECONDS = 300;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 20, updatable = false)
    private String usageNo;

    @Column(nullable = false, updatable = false)
    private UUID requestId;

    @Column(nullable = false, updatable = false)
    private Long warehouseId;

    @Column(nullable = false, length = 50, updatable = false)
    private String sku;

    @Column(nullable = false, updatable = false)
    private int quantity;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(nullable = false, updatable = false)
    private UsageReason reason;

    @Column(length = 200, updatable = false)
    private String memo;

    @Column(name = "before_qty", nullable = false, updatable = false)
    private int beforeQuantity;

    @Column(name = "after_qty", nullable = false, updatable = false)
    private int afterQuantity;

    @Column(nullable = false, updatable = false)
    private int safetyStock;

    @Column(name = "actor_employee_no", nullable = false, length = 32, updatable = false)
    private String actorEmployeeNo;

    @Column(nullable = false, length = 50, updatable = false)
    private String actorName;

    @CreationTimestamp(source = SourceType.DB)
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(nullable = false)
    private ReplenishStatus replenishStatus;

    @Column(name = "replenish_qty", updatable = false)
    private Integer replenishQuantity;

    @Column(length = 40)
    private String soNumber;

    @Column(length = 60)
    private String replenishErrorCode;

    @Column(nullable = false)
    private int replenishRetries;

    private Instant replenishNextAt;

    @Column(length = 500)
    private String replenishLastError;

    @Column(nullable = false)
    private Instant replenishUpdatedAt;

    /**
     * 차감과 같은 트랜잭션에서 만든다. 자동 발주가 필요하면 처음부터 PENDING(다음 재시도 5분 뒤)으로 저장한다:
     * 커밋 직후 바로 부르는 호출이 서버 중단 등으로 못 끝나도 재시도가 줍는다
     */
    public static StockUsage create(String usageNo, UUID requestId, Long warehouseId, String sku, int quantity,
                                    UsageReason reason, String memo, int beforeQuantity, int safetyStock,
                                    String actorEmployeeNo, String actorName, Instant now) {
        StockUsage usage = new StockUsage();
        usage.usageNo = usageNo;
        usage.requestId = requestId;
        usage.warehouseId = warehouseId;
        usage.sku = sku;
        usage.quantity = quantity;
        usage.reason = reason;
        usage.memo = memo;
        usage.beforeQuantity = beforeQuantity;
        usage.afterQuantity = beforeQuantity - quantity;
        usage.safetyStock = safetyStock;
        usage.actorEmployeeNo = actorEmployeeNo;
        usage.actorName = actorName;
        // 처리 후 현재고 < 적용 안전재고면 부족분만큼 자동 발주(안전재고 0이면 발주 안 함)
        if (safetyStock > 0 && usage.afterQuantity < safetyStock) {
            usage.replenishStatus = ReplenishStatus.PENDING;
            usage.replenishQuantity = safetyStock - usage.afterQuantity;
            usage.replenishNextAt = now.plusSeconds(RETRY_INTERVAL_SECONDS);
        } else {
            usage.replenishStatus = ReplenishStatus.NOT_NEEDED;
        }
        usage.replenishUpdatedAt = now;
        return usage;
    }

    public boolean needsReplenish() {
        return replenishStatus == ReplenishStatus.PENDING;
    }

    /** Sales가 주문을 만들었거나(CREATED) 진행 중 주문에 연결함(EXISTING) */
    public void replenished(String soNumber, boolean created, Instant now) {
        this.replenishStatus = created ? ReplenishStatus.CREATED : ReplenishStatus.EXISTING;
        this.soNumber = soNumber;
        this.replenishErrorCode = null;
        this.replenishNextAt = null;
        this.replenishLastError = null;
        this.replenishUpdatedAt = now;
    }

    /** 주문 미생성 확정(Sales 업무 오류): 재시도하지 않는다 */
    public void replenishFailed(String errorCode, Instant now) {
        this.replenishStatus = ReplenishStatus.FAILED;
        this.replenishErrorCode = errorCode;
        this.replenishNextAt = null;
        this.replenishUpdatedAt = now;
    }

    /** 결과를 알 수 없고 재시도로도 풀 수 없음(인증·권한 오류, 키 불일치 등) 또는 재시도를 다 씀: 운영 확인 */
    public void replenishCheckRequired(String error, Instant now) {
        this.replenishStatus = ReplenishStatus.CHECK_REQUIRED;
        this.replenishLastError = truncate(error);
        this.replenishNextAt = null;
        this.replenishUpdatedAt = now;
    }

    /**
     * 결과 모름(타임아웃·연결 실패·5xx): 보류 상태로 두고 5분 뒤 다시. countRetry = 주기 재시도에서 부른 경우(횟수 +1).
     * 12회를 다 쓰면 확인 필요
     */
    public void replenishUnknown(String error, boolean countRetry, Instant now) {
        if (countRetry) {
            this.replenishRetries++;
        }
        if (this.replenishRetries >= MAX_RETRIES) {
            replenishCheckRequired(error, now);
            return;
        }
        this.replenishStatus = ReplenishStatus.PENDING;
        this.replenishLastError = truncate(error);
        this.replenishNextAt = now.plusSeconds(RETRY_INTERVAL_SECONDS);
        this.replenishUpdatedAt = now;
    }

    private static String truncate(String value) {
        return (value == null || value.length() <= 500) ? value : value.substring(0, 500);
    }
}
