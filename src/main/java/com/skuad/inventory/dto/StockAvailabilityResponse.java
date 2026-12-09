package com.skuad.inventory.dto;

import java.util.List;

import com.skuad.inventory.domain.SafetyStockSource;

/**
 * IV-API-03 응답 (07 게시본). items는 SKU 오름차순, missingSkus는 부품 사본에도 없는 SKU.
 * 비활성 창고도 200 + warehouseActive false로 돌려주고 승인 거절 판단은 Sales가 한다.
 */
public record StockAvailabilityResponse(
        String warehouseCode,
        boolean warehouseActive,
        List<AvailableItem> items,
        List<String> missingSkus
) {

    /** availableQuantity = 현재고(D-18). 재고 행이 없으면 0, 안전재고는 부품 기본값 */
    public record AvailableItem(
            String sku,
            int availableQuantity,
            int safetyStock,
            SafetyStockSource safetyStockSource
    ) {
    }
}
