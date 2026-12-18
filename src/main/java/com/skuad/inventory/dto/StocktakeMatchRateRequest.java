package com.skuad.inventory.dto;

import jakarta.validation.constraints.Pattern;

/** 실재고 일치율 기간 (AD-API-03). yyyy-MM-dd(서울), 둘 다 선택. 비우면 그쪽 끝은 제한 없음(기본 = 전체 기간, DEC-115) */
public record StocktakeMatchRateRequest(
        @Pattern(regexp = "\\d{4}-\\d{2}-\\d{2}", message = "yyyy-MM-dd 형식이어야 합니다.")
        String startDate,

        @Pattern(regexp = "\\d{4}-\\d{2}-\\d{2}", message = "yyyy-MM-dd 형식이어야 합니다.")
        String endDate
) {
}
