package com.skuad.inventory.dto;

import com.skuad.inventory.domain.ReplenishStatus;
import com.skuad.inventory.domain.StockUsage;

/**
 * 현장 사용 출고 결과 (US-API-01, DEC-95 D-3). currentQuantity = 처리 후 현재고, safetyStock = 적용 안전재고.
 * 같은 requestId 재요청은 수량 칸은 처음 값, autoReplenish만 지금 상태(DEC-117)
 */
public record StockUsageResponse(
        String usageNo,
        String sku,
        String warehouseCode,
        int quantity,
        int currentQuantity,
        int safetyStock,
        AutoReplenish autoReplenish
) {
    /**
     * 자동 발주 결과. status: NOT_NEEDED·CREATED·EXISTING·PENDING·FAILED (확인 필요도 PENDING으로 보임).
     * soNumber는 CREATED·EXISTING일 때, errorCode는 FAILED일 때 Sales 오류 코드. 그 밖에는 null
     */
    public record AutoReplenish(ReplenishStatus status, String soNumber, String errorCode) {
    }

    public static StockUsageResponse of(StockUsage usage, String warehouseCode) {
        ReplenishStatus status = usage.getReplenishStatus().forClient();
        String soNumber = (status == ReplenishStatus.CREATED || status == ReplenishStatus.EXISTING) ? usage.getSoNumber() : null;
        String errorCode = (status == ReplenishStatus.FAILED) ? usage.getReplenishErrorCode() : null;
        return new StockUsageResponse(usage.getUsageNo(), usage.getSku(), warehouseCode, usage.getQuantity(),
                usage.getAfterQuantity(), usage.getSafetyStock(), new AutoReplenish(status, soNumber, errorCode));
    }
}
