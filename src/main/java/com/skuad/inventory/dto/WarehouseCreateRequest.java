package com.skuad.inventory.dto;

import java.util.Locale;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 창고 등록 요청 (WH-API-01, FR-WH-01). 필드 하나씩 보는 검사는 여기서,
 * 필드끼리 맞아야 하는 검사(코드 접두어 ↔ 유형, 담당 창고 유무·활성 본사 창고)는 서비스에서 한다.
 * 코드는 앞뒤 공백 제거 + 대문자로 맞춘 뒤 검사한다(업무 코드 정규화 규칙).
 */
public record WarehouseCreateRequest(
        @NotBlank(message = "필수 값입니다.")
        @Pattern(regexp = "WH-(HQ|BR)-[0-9]{3,14}", message = "WH-HQ- 또는 WH-BR- 뒤에 숫자 3자리 이상, 전체 20자 이하여야 합니다.")
        String code,

        @NotBlank(message = "필수 값입니다.")
        @Size(max = 50, message = "50자 이하로 입력해 주세요.")
        String name,

        @NotNull(message = "필수 값입니다.")
        @Pattern(regexp = "HQ|BRANCH", message = "HQ, BRANCH 중 하나여야 합니다.")
        String type,

        String supplyWarehouseCode,

        @Size(max = 200, message = "200자 이하로 입력해 주세요.")
        String address
) {
    public WarehouseCreateRequest {
        code = (code == null) ? null : code.strip().toUpperCase(Locale.ROOT);
        name = (name == null) ? null : name.strip();
        supplyWarehouseCode = (supplyWarehouseCode == null || supplyWarehouseCode.isBlank())
                ? null : supplyWarehouseCode.strip().toUpperCase(Locale.ROOT);
        address = (address == null || address.isBlank()) ? null : address.strip();
    }
}
