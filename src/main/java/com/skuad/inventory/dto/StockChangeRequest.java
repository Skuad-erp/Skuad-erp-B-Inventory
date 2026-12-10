package com.skuad.inventory.dto;

import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * IV-API-01 요청 (07 게시본). 필드 하나씩 보는 검사는 여기서, 처리 종류에 따라 달라지는 검사
 * (주문번호 접두어, 수령 지점 유무, 수량 하한, 라인 중복)는 서비스에서 한다.
 */
public record StockChangeRequest(
        @NotNull(message = "필수 값입니다.")
        @Pattern(regexp = "PO_RECEIVE|SO_SHIP|SO_ARRIVE", message = "PO_RECEIVE, SO_SHIP, SO_ARRIVE 중 하나여야 합니다.")
        String changeType,

        @NotBlank(message = "필수 값입니다.")
        @Size(max = 40, message = "40자 이하여야 합니다.")
        String orderNo,

        @NotBlank(message = "필수 값입니다.")
        @Size(max = 20, message = "20자 이하여야 합니다.")
        String warehouseCode,

        @Size(max = 20, message = "20자 이하여야 합니다.")
        String destinationWarehouseCode,

        @NotNull(message = "필수 값입니다.")
        LocalDate businessDate,

        @NotNull(message = "필수 값입니다.")
        @Valid
        Actor actor,

        @NotNull(message = "필수 값입니다.")
        @Size(min = 1, max = 100, message = "1~100줄까지 보낼 수 있습니다.")
        List<@NotNull(message = "null인 라인은 보낼 수 없습니다.") @Valid Line> lines
) {

    /** 실행자: 검증된 사용자 JWT의 사번(sub)·이름(name) */
    public record Actor(
            @NotBlank(message = "필수 값입니다.")
            @Size(max = 32, message = "32자 이하여야 합니다.")
            String employeeNumber,

            @NotBlank(message = "필수 값입니다.")
            @Size(max = 50, message = "50자 이하여야 합니다.")
            String name
    ) {
    }

    public record Line(
            @NotNull(message = "필수 값입니다.")
            @Min(value = 1, message = "1~100이어야 합니다.")
            @Max(value = 100, message = "1~100이어야 합니다.")
            Integer lineNo,

            @NotBlank(message = "필수 값입니다.")
            String sku,

            @NotNull(message = "필수 값입니다.")
            @Min(value = 0, message = "0 이상이어야 합니다.")
            Integer quantity
    ) {
    }
}
