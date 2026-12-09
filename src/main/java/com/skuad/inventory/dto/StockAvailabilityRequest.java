package com.skuad.inventory.dto;

import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** IV-API-03 요청. skus는 보낸 배열 기준 1~100개(중복 포함해 셈). 형식 검사는 정규화 뒤 서비스에서 한다 */
public record StockAvailabilityRequest(
        @NotBlank(message = "필수 값입니다.")
        String warehouseCode,

        @NotNull(message = "필수 값입니다.")
        @Size(min = 1, max = 100, message = "1~100개까지 보낼 수 있습니다.")
        List<String> skus
) {
}
