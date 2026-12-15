package com.skuad.inventory.dto;

import java.time.OffsetDateTime;

import com.skuad.inventory.domain.SafetyStockSource;
import com.skuad.inventory.domain.StockStatus;

/**
 * 재고 목록 한 줄 = (부품 × 창고) (ST-API-01, FR-ST-01). 필드 이름은 웹 IV-01과 맞춤(DEC-94·109).
 * safetyStock = 적용 안전재고(창고별 값, 없으면 부품 기본값 — 출처는 safetyStockSource). 시각은 서울(+09:00)
 */
public record StockListItemResponse(
        String sku,
        String itemName,
        String category,
        boolean itemActive,
        String warehouseCode,
        String warehouseName,
        int currentQuantity,
        int safetyStock,
        SafetyStockSource safetyStockSource,
        StockStatus status,
        String location,
        OffsetDateTime lastAdjustedAt
) {
}
