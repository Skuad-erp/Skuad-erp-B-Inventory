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

        @Pattern(regexp = NOT_BLANK, message = "빈 값으로 바꿀 수 없습니다.")
        @Size(max = 50, message = "50자 이하로 입력해 주세요.")
        String name,

        @Size(max = 200, message = "200자 이하로 입력해 주세요.")
        String address,

        String supplyWarehouseCode,

        @NotNull(message = "필수 값입니다.")
        Long version
) {
    /**
     * 공백 아닌 글자가 하나라도 있어야 함(null은 @Pattern이 건너뛰어 "안 보냄"으로 남는다).
     * ".*\\S.*"는 줄바꿈이 섞인 긴 입력에서 처리 시간이 길이의 제곱으로 커져서(64,000자 약 7초, Item PR #18 리뷰)
     * 앞에서부터 첫 글자만 찾는 형태로 쓴다. 줄바꿈이 있어도 공백 아닌 글자가 있으면 통과(등록의 @NotBlank와 같음)
     */
    private static final String NOT_BLANK = "(?s)(?=.*?\\S).*";

    public WarehouseUpdateRequest {
        code = (code == null) ? null : code.strip().toUpperCase(Locale.ROOT);
        type = (type == null) ? null : type.strip();
        name = (name == null) ? null : name.strip();
        supplyWarehouseCode = (supplyWarehouseCode == null) ? null : supplyWarehouseCode.strip().toUpperCase(Locale.ROOT);
    }
}
