package com.skuad.inventory.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.skuad.inventory.domain.Warehouse;
import com.skuad.inventory.domain.WarehouseErrorCode;
import com.skuad.inventory.domain.WarehouseType;
import com.skuad.inventory.dto.InternalWarehouseResponse;
import com.skuad.inventory.dto.TenancyResponse;
import com.skuad.inventory.dto.WarehouseSearchResponse;
import com.skuad.inventory.global.error.BusinessException;
import com.skuad.inventory.global.error.CommonErrorCode;
import com.skuad.inventory.global.util.CodeNormalizer;
import com.skuad.inventory.repository.WarehouseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 창고·소속 조회 (IV-API-04·05·07, TN-API-01). 코드는 앞뒤 공백 제거 + 대문자로 맞춘 뒤 찾는다(SKU 정규화와 같은 규칙) */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WarehouseQueryService {

    private static final int MAX_KEYWORD_LENGTH = 50;

    private final WarehouseRepository warehouseRepository;

    /** IV-API-04: 없으면 404 WAREHOUSE_NOT_FOUND. 지점이면 담당 본사 창고의 이름·활성 여부까지 */
    public InternalWarehouseResponse getWarehouse(String warehouseCode) {
        Warehouse warehouse = warehouseRepository.findByCode(CodeNormalizer.normalize(warehouseCode))
                .orElseThrow(() -> new BusinessException(WarehouseErrorCode.WAREHOUSE_NOT_FOUND));
        Warehouse supply = null;
        if (warehouse.getSupplyWarehouseCode() != null) {
            // DB FK는 코드가 있는지만 보장하고 유형은 보지 않는다. 담당 창고가 없거나 본사 창고가 아니면
            // 데이터가 깨진 것이라 Sales에 틀린 판단 근거를 주지 않도록 500으로 드러낸다
            supply = warehouseRepository.findByCode(warehouse.getSupplyWarehouseCode())
                    // filter에서 본사 창고가 아니면 빈 Optional이 됨 -> orElseThrow로 이어짐(없을 때와 같은 예외로 처리됨)
                    .filter(candidate -> candidate.getType() == WarehouseType.HQ)
                    .orElseThrow(() -> new IllegalStateException(
                            "담당 창고가 없거나 본사 창고가 아님: " + warehouse.getSupplyWarehouseCode()));
        }
        return InternalWarehouseResponse.of(warehouse, supply);
    }

    /**
     * IV-API-05 (FR-TN-02): "HQ"는 본사, 지점 창고 코드는 지점(비활성도 200 + active false).
     * 없는 코드와 본사 창고 코드(WH-HQ-*)는 소속이 아니므로 404 TENANCY_NOT_FOUND
     */
    public TenancyResponse getTenancy(String tenancyCode) {
        String code = CodeNormalizer.normalize(tenancyCode);
        if (TenancyResponse.HQ_CODE.equals(code)) {
            return TenancyResponse.headquarters();
        }
        return warehouseRepository.findByCode(code)
                .filter(Warehouse::isBranch)
                .map(TenancyResponse::branch)
                .orElseThrow(() -> new BusinessException(WarehouseErrorCode.TENANCY_NOT_FOUND));
    }

    /**
     * IV-API-07 지점명 검색 (Sales 본사 발주 검색용). 앞뒤 공백을 지운 검색어가 이름에 들어간 지점 코드를 모두 준다.
     * 폐점한 지점의 과거 발주도 찾아야 해서 비활성 지점도 포함한다. 본사 창고는 제외.
     * 검색어 없음·공백만·50자 초과는 400 VALIDATION_ERROR
     */
    public WarehouseSearchResponse searchBranches(String keyword) {
        String trimmed = (keyword == null) ? "" : keyword.strip();
        // 글자 수는 코드 포인트로 센다: length()는 UTF-16 단위라 이모지·확장 한자 같은 보충 문자를 2글자로 셈
        if (trimmed.isEmpty() || trimmed.codePointCount(0, trimmed.length()) > MAX_KEYWORD_LENGTH) {
            throw new BusinessException(CommonErrorCode.VALIDATION_ERROR,
                    Map.of("keyword", "앞뒤 공백을 뺀 1~" + MAX_KEYWORD_LENGTH + "자여야 합니다."));
        }
        List<String> codes = warehouseRepository.findCodesByTypeAndNameLike(
                WarehouseType.BRANCH, "%" + escapeLike(trimmed) + "%");
        return new WarehouseSearchResponse(codes);
    }

    /** LIKE 특수 문자(\, %, _)를 글자 그대로 찾도록 \로 이스케이프 */
    private static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /**
     * TN-API-01 소속 목록 (FR-TN-01): 본사(HQ, "본사") 1건 + 지점 창고. 본사 창고(WH-HQ-*)는 소속이 아니라서 뺀다.
     * 기본은 활성 지점만, includeInactive면 비활성(폐점) 지점도(그 지점 소속으로 남은 사용자의 소속명 표시용). HQ 먼저, 지점은 코드 오름차순
     */
    public List<TenancyResponse> getTenancies(boolean includeInactive) {
        List<Warehouse> branches = includeInactive
                ? warehouseRepository.findByTypeOrderByCodeAsc(WarehouseType.BRANCH)
                : warehouseRepository.findByTypeAndActiveTrueOrderByCodeAsc(WarehouseType.BRANCH);
        List<TenancyResponse> tenancies = new ArrayList<>(branches.size() + 1);
        tenancies.add(TenancyResponse.headquarters());
        branches.forEach(branch -> tenancies.add(TenancyResponse.branch(branch)));
        return tenancies;
    }
}
