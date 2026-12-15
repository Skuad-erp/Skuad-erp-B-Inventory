package com.skuad.inventory.dto;

import java.util.Locale;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 창고 수정 요청 (WH-API-04, FR-WH-03). 보낸 칸만 바꾼다(null = 그대로).
 * - name: 보내면 1~50자. address: 빈 문자열이면 지운다. supplyWarehouseCode: 지점만, 활성 본사 창고
 * - code·type은 바꿀 수 없다(D-09): 지금 값과 다르면 400 IMMUTABLE_FIELD (같은 값을 다시 보내는 건 허용)
 * - version: 화면에서 본 값. 지금 값과 다르면 409
 */
public record WarehouseUpdateRequest(
        String code,

        String type,

        @Pattern(regexp = ".*\\S.*", message = "빈 값으로 바꿀 수 없습니다.")
        @Size(max = 50, message = "50자 이하로 입력해 주세요.")
        String name,

        @Size(max = 200, message = "200자 이하로 입력해 주세요.")
        String address,

        String supplyWarehouseCode,

        @NotNull(message = "필수 값입니다.")
        Long version
) {
    public WarehouseUpdateRequest {
        code = (code == null) ? null : code.strip().toUpperCase(Locale.ROOT);
        type = (type == null) ? null : type.strip();
        name = (name == null) ? null : name.strip();
        supplyWarehouseCode = (supplyWarehouseCode == null) ? null : supplyWarehouseCode.strip().toUpperCase(Locale.ROOT);
    }
}
