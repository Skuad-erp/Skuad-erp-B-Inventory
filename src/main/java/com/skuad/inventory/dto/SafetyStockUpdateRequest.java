package com.skuad.inventory.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * 창고별 안전재고 수정 요청 (ST-API-05, FR-ST-06). 0 이상 정수, 또는 null(창고별 값을 지우고 부품 기본값 사용).
 * 칸을 아예 빼면 "지우기"와 구분할 수 없어서 칸은 필수(빠지면 400 REQUEST_INVALID_FORMAT)
 */
public record SafetyStockUpdateRequest(
        @JsonProperty(required = true)
        @PositiveOrZero(message = "0 이상이어야 합니다.")
        Integer safetyStock
) {
}
