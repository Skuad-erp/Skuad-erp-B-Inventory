package com.skuad.inventory.dto;

/**
 * 실재고 일치율 (AD-API-03, FR-AD-03 · 프로젝트 KPI). 실사 보정 기록 중 변동 0(실사 일치)의 비율.
 * matchRate = 일치 ÷ 실사 × 100, 소수 첫째 자리 반올림(20건 중 19건 = 95.0). 실사가 0건이면 산출할 수 없어 null.
 * 일반 증가·감소와 초기 시드는 세지 않는다. 비활성 창고의 실사도 센다
 */
public record StocktakeMatchRateResponse(
        String startDate,
        String endDate,
        long stocktakeCount,
        long matchedCount,
        Double matchRate
) {
}
