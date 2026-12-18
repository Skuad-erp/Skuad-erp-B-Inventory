package com.skuad.inventory.dto;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import com.skuad.inventory.domain.MovementType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 재고 이동 이력 검색 조건 (MV-API-01, FR-MV-03). 이름·기본값은 웹 IV-03 코드와 맞춤(12/16 DEC-112).
 * - keyword: 부품명·SKU 부분 일치, 50자 이내 / warehouseCodes·types: 여러 개(되풀이 또는 쉼표)
 * - startDate·endDate: yyyy-MM-dd(서울). 비우면 종료일 = 오늘, 시작일 = 종료일 포함 30일. 최대 365일(서비스에서 검사)
 * - sort: occurredAt(기본)·name·warehouse·type·quantity·actor + direction(기본 desc)
 * - page 1부터, size 20·50·100(기본 50)
 */
public record MovementSearchRequest(
        @Size(max = 50, message = "50자 이하로 입력해 주세요.")
        String keyword,

        @Size(max = 100, message = "100개 이하로 보내 주세요.")
        List<String> warehouseCodes,

        // possessive 반복(*+): 아주 긴 값에서도 스택이 넘치지 않게(PR #25 리뷰와 같음)
        @Pattern(regexp = "(?:INBOUND|OUTBOUND|ADJUST|FIELD_USE)(?:,(?:INBOUND|OUTBOUND|ADJUST|FIELD_USE))*+",
                message = "INBOUND, OUTBOUND, ADJUST, FIELD_USE 중에서 골라 주세요.")
        String types,

        @Pattern(regexp = "\\d{4}-\\d{2}-\\d{2}", message = "yyyy-MM-dd 형식이어야 합니다.")
        String startDate,

        @Pattern(regexp = "\\d{4}-\\d{2}-\\d{2}", message = "yyyy-MM-dd 형식이어야 합니다.")
        String endDate,

        @Pattern(regexp = "occurredAt|name|warehouse|type|quantity|actor",
                message = "occurredAt, name, warehouse, type, quantity, actor 중 하나여야 합니다.")
        String sort,

        @Pattern(regexp = "asc|desc", message = "asc, desc 중 하나여야 합니다.")
        String direction,

        @Min(value = 1, message = "1 이상이어야 합니다.")
        @Max(value = 100_000, message = "100000 이하여야 합니다.")
        Integer page,

        @Pattern(regexp = "20|50|100", message = "20, 50, 100 중 하나여야 합니다.")
        String size
) {
    public MovementSearchRequest {
        keyword = blankToNull(keyword);
        warehouseCodes = (warehouseCodes == null) ? null : warehouseCodes.stream()
                .filter(Objects::nonNull)
                .map(code -> code.strip().toUpperCase(Locale.ROOT))
                .filter(code -> !code.isEmpty())
                .distinct()
                .toList();
        if (warehouseCodes != null && warehouseCodes.isEmpty()) {
            warehouseCodes = null;
        }
        types = (blankToNull(types) == null) ? null : types.replace(" ", "").toUpperCase(Locale.ROOT);
        startDate = blankToNull(startDate);
        endDate = blankToNull(endDate);
        sort = defaultIfBlank(sort, "occurredAt");
        direction = defaultIfBlank(direction, "desc");
        page = (page == null) ? 1 : page;
        size = defaultIfBlank(size, "50");
    }

    /** 유형 필터. null이면 전체 */
    public List<MovementType> movementTypes() {
        return (types == null) ? null : Arrays.stream(types.split(",")).distinct().map(MovementType::valueOf).toList();
    }

    public int pageSize() {
        return Integer.parseInt(size);
    }

    public long offset() {
        return (long) (page - 1) * pageSize();
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.strip();
    }

    private static String defaultIfBlank(String value, String defaultValue) {
        String stripped = blankToNull(value);
        return (stripped == null) ? defaultValue : stripped;
    }
}
