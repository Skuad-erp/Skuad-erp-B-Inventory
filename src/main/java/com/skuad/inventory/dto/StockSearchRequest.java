package com.skuad.inventory.dto;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import com.skuad.inventory.domain.StockStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 재고 목록 검색 조건 (ST-API-01, FR-ST-01). 팀 목록 규칙(04 결정 9)과 웹 IV-01 합의(DEC-94·109)를 따른다.
 * - keyword: 부품명·SKU 부분 일치, 대소문자 무시, 50자 이내
 * - warehouseCodes: 여러 개(같은 이름 되풀이 또는 쉼표). 비우면 조회 범위의 활성 창고 전체
 * - status: OUT·SHORTAGE·NORMAL·EXCESS 여러 개(되풀이 또는 쉼표)
 * - sort: name(기본)·sku·warehouse·currentQuantity·safetyStock·safetyRatio·status·lastAdjustedAt + direction
 * - page 1부터, size 10·20·50(기본 20)
 */
public record StockSearchRequest(
        @Size(max = 50, message = "50자 이하로 입력해 주세요.")
        String keyword,

        @Size(max = 100, message = "100개 이하로 보내 주세요.")
        List<String> warehouseCodes,

        // 반복을 possessive(*+)로: 되돌아갈 자리를 쌓지 않아 아주 긴 입력(OUT를 1,536번 이어 붙인 6,143자)에서도 스택이 넘치지 않는다(PR #25 리뷰)
        @Pattern(regexp = "(?:OUT|SHORTAGE|NORMAL|EXCESS)(?:,(?:OUT|SHORTAGE|NORMAL|EXCESS))*+",
                message = "OUT, SHORTAGE, NORMAL, EXCESS 중에서 골라 주세요.")
        String status,

        @Pattern(regexp = "name|sku|warehouse|currentQuantity|safetyStock|safetyRatio|status|lastAdjustedAt",
                message = "name, sku, warehouse, currentQuantity, safetyStock, safetyRatio, status, lastAdjustedAt 중 하나여야 합니다.")
        String sort,

        @Pattern(regexp = "asc|desc", message = "asc, desc 중 하나여야 합니다.")
        String direction,

        @Min(value = 1, message = "1 이상이어야 합니다.")
        @Max(value = 100_000, message = "100000 이하여야 합니다.")
        Integer page,

        @Pattern(regexp = "10|20|50", message = "10, 20, 50 중 하나여야 합니다.")
        String size
) {
    /** 값 정리·기본값. 창고 코드는 대문자, 빈 값·중복은 뺀다. 상태는 대문자·공백 제거(같은 이름 되풀이는 쉼표로 합쳐져 들어온다) */
    public StockSearchRequest {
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
        status = (blankToNull(status) == null) ? null : status.replace(" ", "").toUpperCase(Locale.ROOT);
        sort = defaultIfBlank(sort, "name");
        direction = defaultIfBlank(direction, "asc");
        page = (page == null) ? 1 : page;
        size = defaultIfBlank(size, "20");
    }

    /** 상태 필터. null이면 전체 */
    public List<StockStatus> statuses() {
        return (status == null) ? null : Arrays.stream(status.split(",")).distinct().map(StockStatus::valueOf).toList();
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
