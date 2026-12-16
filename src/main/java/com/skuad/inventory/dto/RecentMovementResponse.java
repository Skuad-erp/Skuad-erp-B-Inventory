package com.skuad.inventory.dto;

import java.time.OffsetDateTime;

import com.skuad.inventory.domain.MovementType;

/**
 * 부품별 재고 상세의 최근 이동 한 건 (ST-API-03, FR-ST-04 "일시·유형·수량·담당자").
 * 칸 이름은 웹 IV-01 상세 패널과 맞춤(movedAt·type·quantity·actorName), 여러 창고를 함께 보여 주므로 창고 코드·이름을 더함(DEC-110).
 * quantity는 부호 있는 변동량(입고 +, 출고 −). 시드 초기 재고의 담당자는 "시스템"
 */
public record RecentMovementResponse(
        OffsetDateTime movedAt,
        MovementType type,
        int quantity,
        String actorName,
        String warehouseCode,
        String warehouseName
) {
}
