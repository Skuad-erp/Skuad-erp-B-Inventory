package com.skuad.inventory.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 본사 대시보드 재고 지표 (KP-API-01, FR-KP-01) — 웹 DA-01 재고 카드 3개 + 최근 7일 활동 차트. 총 SKU는 Item IT-API-07.
 * 칸 이름은 재고 화면 상단 지표(ST-API-02)와 같음(DEC-112). 활성 창고 전체 기준.
 * - shortageCount·outOfStockCount: (부품 × 창고) 행 수 (F-06)
 * - recentAdjustmentCount: 지금부터 7일 전까지 재고 직접 조정 건수(시드 초기 재고 제외)
 * - daily: 오늘 포함 최근 7일(서울 날짜, 오래된 날부터). 입고·출고는 수량 합(출고는 양수로), 조정은 건수. 없는 날은 0
 * - asOf: 집계 시각(화면 "마지막 업데이트")
 */
public record InventoryDashboardResponse(
        long shortageCount,
        long outOfStockCount,
        long recentAdjustmentCount,
        List<Daily> daily,
        OffsetDateTime asOf
) {

    public record Daily(LocalDate date, long inboundQuantity, long outboundQuantity, long adjustmentCount) {
    }
}
