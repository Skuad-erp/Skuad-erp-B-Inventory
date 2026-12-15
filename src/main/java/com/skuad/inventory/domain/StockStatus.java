package com.skuad.inventory.domain;

/**
 * 재고 상태 (FR-ST-02). 이름은 웹 IV-01과 맞춤(12/15 DEC-109). 선언 순서 = 정렬 오름차순(위험한 순, DEC-94)
 * - OUT 없음: 현재고 0
 * - SHORTAGE 부족: 0 &lt; 현재고 &lt; 적용 안전재고
 * - EXCESS 과잉: 적용 안전재고 &gt; 0이고 현재고 &gt; 적용 안전재고 × 3 (F-05)
 * - NORMAL 정상: 그 외
 * 재고 목록 SQL(StockSearchRepository)도 같은 규칙으로 계산한다
 */
public enum StockStatus {
    OUT,
    SHORTAGE,
    NORMAL,
    EXCESS;

    /** 과잉 기준: 적용 안전재고의 몇 배 초과인가 (F-05, 상수로 분리) */
    public static final int EXCESS_MULTIPLIER = 3;

    public static StockStatus of(int currentQuantity, int appliedSafetyStock) {
        if (currentQuantity == 0) {
            return OUT;
        }
        if (currentQuantity < appliedSafetyStock) {
            return SHORTAGE;
        }
        // long으로 곱한다: 안전재고가 아주 크면(약 7억 이상) int 곱셈이 넘쳐 음수가 되어 과잉으로 잘못 판정된다
        if (appliedSafetyStock > 0 && currentQuantity > (long) appliedSafetyStock * EXCESS_MULTIPLIER) {
            return EXCESS;
        }
        return NORMAL;
    }
}
