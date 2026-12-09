package com.skuad.inventory.service;

import java.util.Locale;

import com.skuad.inventory.domain.Warehouse;
import com.skuad.inventory.domain.WarehouseErrorCode;
import com.skuad.inventory.domain.WarehouseType;
import com.skuad.inventory.dto.InternalWarehouseResponse;
import com.skuad.inventory.dto.TenancyResponse;
import com.skuad.inventory.global.error.BusinessException;
import com.skuad.inventory.repository.WarehouseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 창고·소속 조회 (IV-API-04·05). 코드는 앞뒤 공백 제거 + 대문자로 맞춘 뒤 찾는다(SKU 정규화와 같은 규칙) */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WarehouseQueryService {

    private final WarehouseRepository warehouseRepository;

    /** IV-API-04: 없으면 404 WAREHOUSE_NOT_FOUND. 지점이면 담당 본사 창고의 이름·활성 여부까지 */
    public InternalWarehouseResponse getWarehouse(String warehouseCode) {
        Warehouse warehouse = warehouseRepository.findByCode(normalize(warehouseCode))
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
        String code = normalize(tenancyCode);
        if (TenancyResponse.HQ_CODE.equals(code)) {
            return TenancyResponse.headquarters();
        }
        return warehouseRepository.findByCode(code)
                .filter(Warehouse::isBranch)
                .map(TenancyResponse::branch)
                .orElseThrow(() -> new BusinessException(WarehouseErrorCode.TENANCY_NOT_FOUND));
    }

    private static String normalize(String code) {
        return code.strip().toUpperCase(Locale.ROOT);
    }
}
