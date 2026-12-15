package com.skuad.inventory.dto;

/**
 * 재고 화면 상단 지표 (ST-API-02, FR-ST-03). 조회 범위(본사 전체 활성 창고 / 지점 자기 지점) 전체 기준, 목록의 검색·필터와 무관.
 * - totalSkuCount: 고유 SKU 수
 * - shortageCount·outOfStockCount: (부품 × 창고) 행 수 (F-06, 화면 라벨 "건")
 * - recentAdjustmentCount: 최근 7일 재고 직접 조정 건수(실사 일치 포함). 시드 초기 재고는 조정 기록이 아니라 들어가지 않는다
 * 이름은 웹 IV-01과 맞춤(DEC-109)
 */
public record StockSummaryResponse(
        long totalSkuCount,
        long shortageCount,
        long outOfStockCount,
        long recentAdjustmentCount
) {
}
