package com.skuad.inventory.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 현장 사용 출고 요청 (US-API-01, FR-US-01, DEC-95). 출고 창고는 받지 않고 로그인 토큰의 지점(tenancy_code)으로 정한다.
 * - requestId: 모바일이 "출고 등록" 때 만든 UUID, 응답을 못 받아 다시 보낼 때는 같은 값
 * - quantity: 1 이상 정수(최대 1,000,000) / reason: REPAIR·EXCHANGE·INSPECTION·OTHER / memo: 200자, OTHER면 필수(서비스에서 확인)
 */
public record StockUsageRequest(
        @NotBlank(message = "필수 값입니다.")
        @Pattern(regexp = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}",
                message = "UUID 형식이어야 합니다.")
        String requestId,

        @NotBlank(message = "필수 값입니다.")
        String sku,

        @NotNull(message = "필수 값입니다.")
        @Min(value = 1, message = "1 이상이어야 합니다.")
        @Max(value = 1_000_000, message = "1000000 이하여야 합니다.")
        Integer quantity,

        @NotNull(message = "필수 값입니다.")
        @Pattern(regexp = "REPAIR|EXCHANGE|INSPECTION|OTHER", message = "REPAIR, EXCHANGE, INSPECTION, OTHER 중 하나여야 합니다.")
        String reason,

        @Size(max = 200, message = "200자 이하여야 합니다.")
        String memo
) {
}
