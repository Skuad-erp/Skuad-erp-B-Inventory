package com.skuad.inventory.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 재고 상태 판정 (FR-ST-02, F-05). 재고 목록 SQL과 같은 규칙 */
class StockStatusTest {

    @Test
    void 없음_부족_정상_과잉() {
        assertThat(StockStatus.of(0, 10)).isEqualTo(StockStatus.OUT);
        assertThat(StockStatus.of(9, 10)).isEqualTo(StockStatus.SHORTAGE);
        assertThat(StockStatus.of(10, 10)).isEqualTo(StockStatus.NORMAL);
        assertThat(StockStatus.of(30, 10)).isEqualTo(StockStatus.NORMAL);   // 3배까지는 정상
        assertThat(StockStatus.of(31, 10)).isEqualTo(StockStatus.EXCESS);
        assertThat(StockStatus.of(5, 0)).isEqualTo(StockStatus.NORMAL);     // 안전재고 0이면 과잉 없음
    }

    @Test
    void 안전재고가_아주_커도_곱셈이_넘치지_않는다() {
        // int로 곱하면 1,000,000,000 × 3이 넘쳐 음수가 되어 과잉으로 잘못 판정된다(PR #25 리뷰)
        assertThat(StockStatus.of(1_000_000_000, 1_000_000_000)).isEqualTo(StockStatus.NORMAL);
    }
}
