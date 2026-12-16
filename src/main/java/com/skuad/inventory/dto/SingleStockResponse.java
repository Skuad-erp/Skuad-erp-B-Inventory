package com.skuad.inventory.dto;

import com.skuad.inventory.domain.SafetyStockSource;

/**
 * 단건 재고 (ST-API-04, FR-ST-05) — IV-02 조정의 기준 version, SO-03·SO-05 품목 줄의 참고 숫자.
 * 재고 행이 없으면 현재고 0 · 부품 기본 안전재고 · ITEM_DEFAULT · version null (12/8 DEC-94)
 */
public record SingleStockResponse(
        int currentQuantity,
        int safetyStock,
        SafetyStockSource safetyStockSource,
        Long version
) {
}
