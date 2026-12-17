package com.skuad.inventory.dto;

import java.time.OffsetDateTime;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** 부품 사본 반영 요청 (IV-API-06, 07 게시본). Item 부품의 지금 값과 원본 수정 시각(updatedAt) */
public record ItemSnapshotRequest(
        @NotBlank(message = "필수 값입니다.")
        @Size(max = 100, message = "100자 이하여야 합니다.")
        String name,

        @NotBlank(message = "필수 값입니다.")
        @Size(max = 50, message = "50자 이하여야 합니다.")
        String category,

        @NotNull(message = "필수 값입니다.")
        @Pattern(regexp = "EA|SET|L|BOX", message = "EA, SET, L, BOX 중 하나여야 합니다.")
        String unit,

        @NotNull(message = "필수 값입니다.")
        @PositiveOrZero(message = "0 이상이어야 합니다.")
        Integer defaultSafetyStock,

        @NotNull(message = "필수 값입니다.")
        Boolean active,

        @NotNull(message = "필수 값입니다.")
        OffsetDateTime sourceUpdatedAt
) {
}
