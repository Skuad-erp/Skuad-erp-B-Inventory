package com.skuad.inventory.dto;

import java.time.OffsetDateTime;

import com.skuad.inventory.domain.MovementReason;
import com.skuad.inventory.domain.MovementSource;
import com.skuad.inventory.domain.MovementType;

/**
 * 재고 이동 이력 한 줄 (MV-API-01, FR-MV-01·03). 칸 이름은 웹 IV-03 코드와 맞춤(DEC-112).
 * quantity = 부호 있는 변동량(원장의 delta, 부품별 상세 최근 이동과 같은 이름). sourceNo는 초기 재고(SEED)면 null.
 * 초기 재고의 실행자는 사번 SYSTEM·이름 "시스템". 시각은 서울(+09:00)
 */
public record MovementListItemResponse(
        long movementId,
        OffsetDateTime occurredAt,
        String sku,
        String itemName,
        String warehouseCode,
        String warehouseName,
        MovementType type,
        int quantity,
        MovementReason reason,
        MovementSource sourceType,
        String sourceNo,
        String actorEmployeeNo,
        String actorName
) {
}
