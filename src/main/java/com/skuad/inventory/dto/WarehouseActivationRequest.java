package com.skuad.inventory.dto;

import jakarta.validation.constraints.NotNull;

/** 창고 활성 전환 요청 (WH-API-05, FR-WH-04). active=false 비활성화, true 재활성화 */
public record WarehouseActivationRequest(
        @NotNull(message = "필수 값입니다.")
        Boolean active
) {
}
