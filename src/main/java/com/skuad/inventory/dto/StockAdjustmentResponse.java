package com.skuad.inventory.dto;

import com.skuad.inventory.domain.AdjustType;

/**
 * 재고 조정 결과 (AD-API-01). 웹이 쓰는 칸은 adjustmentNo·currentQuantity(처리 후 현재고)·version,
 * 나머지는 화면에서 "245 → 242" 같은 표시가 필요할 때 쓰도록 같은 층에 둔다(DEC-115). delta가 0이면 실사 일치(이동 이력 없음)
 */
public record StockAdjustmentResponse(
        String adjustmentNo,
        String sku,
        String warehouseCode,
        AdjustType adjustType,
        int beforeQuantity,
        int currentQuantity,
        int delta,
        long version
) {
}
