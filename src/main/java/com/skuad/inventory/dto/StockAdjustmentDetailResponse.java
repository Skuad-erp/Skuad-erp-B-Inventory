package com.skuad.inventory.dto;

import java.time.OffsetDateTime;

import com.skuad.inventory.domain.AdjustReason;
import com.skuad.inventory.domain.AdjustType;

/**
 * 조정 결과 조회 (AD-API-02). 이동 이력의 출처(ADJ 번호)에서 들어오거나, 조정 뒤 응답을 못 받았을 때 반영 여부를 확인하는 데 쓴다.
 * requestedQuantity = 입력한 수량(실사는 센 수량), stocktakeMatched = 실사 보정인데 변동 0(이동 이력 없음), adjustedAt = 서울 시각
 */
public record StockAdjustmentDetailResponse(
        String adjustmentNo,
        String sku,
        String itemName,
        String warehouseCode,
        String warehouseName,
        AdjustType adjustType,
        int requestedQuantity,
        int beforeQuantity,
        int afterQuantity,
        int delta,
        AdjustReason reason,
        String memo,
        boolean stocktakeMatched,
        String actorEmployeeNo,
        String actorName,
        OffsetDateTime adjustedAt
) {
}
