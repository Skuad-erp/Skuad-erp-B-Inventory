package com.skuad.inventory.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * 재고 직접 조정 요청 (AD-API-01, FR-AD-01·04). 칸 이름은 웹 IV-02 모달 그대로(DEC-115).
 * - quantity: 증가·감소는 바꿀 양(1 이상), 실사 보정은 센 최종 수량(0 이상), 최대 1,000,000. 유형별 최솟값은 서비스에서 본다
 * - memo: 500자, 사유가 OTHER면 필수(공백뿐이면 없는 것으로 봄)
 * - version: 화면에서 본 단건 재고의 version, 재고 행이 없으면 null. "본 적 없음"과 구분하려고 칸은 필수(빠지면 400 REQUEST_INVALID_FORMAT)
 */
public record StockAdjustmentRequest(
        @NotBlank(message = "필수 값입니다.")
        String sku,

        @NotBlank(message = "필수 값입니다.")
        String warehouseCode,

        @NotNull(message = "필수 값입니다.")
        @Pattern(regexp = "INCREASE|DECREASE|STOCKTAKE", message = "INCREASE, DECREASE, STOCKTAKE 중 하나여야 합니다.")
        String adjustType,

        @NotNull(message = "필수 값입니다.")
        @Min(value = 0, message = "0 이상이어야 합니다.")
        @Max(value = 1_000_000, message = "1000000 이하여야 합니다.")
        Integer quantity,

        @NotNull(message = "필수 값입니다.")
        @Pattern(regexp = "MISSING_INBOUND|DAMAGED|STOCKTAKE|RETURNED|OTHER",
                message = "MISSING_INBOUND, DAMAGED, STOCKTAKE, RETURNED, OTHER 중 하나여야 합니다.")
        String reason,

        @Size(max = 500, message = "500자 이하여야 합니다.")
        String memo,

        @JsonProperty(required = true)
        @PositiveOrZero(message = "0 이상이어야 합니다.")
        Long version
) {
}
