package com.skuad.inventory.dto;

import java.util.Map;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/**
 * 창고 목록 검색 조건 (WH-API-02, FR-WH-02, COM-03). Item 부품 목록(ItemSearchRequest)과 같은 규칙.
 * 값 정리·기본값은 compact 생성자에서, 검증은 그다음 @Valid가 한다.
 */
public record WarehouseSearchRequest(
        @Size(max = 50, message = "50자 이하로 입력해 주세요.")
        String keyword,

        @Pattern(regexp = "HQ|BRANCH", message = "HQ, BRANCH 중 하나여야 합니다.")
        String type,

        @Pattern(regexp = "ACTIVE|INACTIVE|ALL", message = "ACTIVE, INACTIVE, ALL 중 하나여야 합니다.")
        String status,

        @Pattern(regexp = "code|name|type|active", message = "code, name, type, active 중 하나여야 합니다.")
        String sort,

        @Pattern(regexp = "asc|desc", message = "asc, desc 중 하나여야 합니다.")
        String direction,

        @Min(value = 1, message = "1 이상이어야 합니다.")
        @Max(value = 100_000, message = "100000 이하여야 합니다.")
        Integer page,

        @Pattern(regexp = "10|20|50", message = "10, 20, 50 중 하나여야 합니다.")
        String size
) {
    /** API 정렬 이름 → 엔티티 필드 이름 (지금은 모두 같다) */
    private static final Map<String, String> SORT_FIELDS = Map.of(
            "code", "code", "name", "name", "type", "type", "active", "active");

    public WarehouseSearchRequest {
        keyword = blankToNull(keyword);
        type = blankToNull(type);
        status = defaultIfBlank(status, "ACTIVE");
        sort = defaultIfBlank(sort, "code");
        direction = defaultIfBlank(direction, "asc");
        page = (page == null) ? 1 : page;
        size = defaultIfBlank(size, "20");
    }

    /**
     * API page는 1부터, Pageable은 0부터. 정렬 값이 같으면 코드 오름차순으로 순서를 고정한다(sort=code면 생략)
     */
    public Pageable toPageable() {
        Sort order = Sort.by(Sort.Direction.fromString(direction), SORT_FIELDS.get(sort));
        if (!"code".equals(sort)) {
            order = order.and(Sort.by(Sort.Direction.ASC, "code"));
        }
        return PageRequest.of(page - 1, Integer.parseInt(size), order);
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.strip();
    }

    private static String defaultIfBlank(String value, String defaultValue) {
        String stripped = blankToNull(value);
        return (stripped == null) ? defaultValue : stripped;
    }
}
