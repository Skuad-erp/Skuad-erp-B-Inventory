package com.skuad.inventory.controller;

import com.skuad.inventory.dto.InternalWarehouseResponse;
import com.skuad.inventory.dto.TenancyResponse;
import com.skuad.inventory.global.response.ApiResponse;
import com.skuad.inventory.service.WarehouseQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 서비스 간 내부 API. Gateway에 연결하지 않는다.
 * 허용 호출자 검사(IV-API-04: procurement·sales, IV-API-05: user-auth)는 인증 이슈(간트 3.4.5)에서 붙인다.
 */
@RestController
@RequestMapping("/internal/inventory")
@RequiredArgsConstructor
public class InternalWarehouseController {

    private final WarehouseQueryService warehouseQueryService;

    /** IV-API-04 창고 조회 */
    @GetMapping("/warehouses/{warehouseCode}")
    public ApiResponse<InternalWarehouseResponse> getWarehouse(@PathVariable String warehouseCode) {
        return ApiResponse.ok(warehouseQueryService.getWarehouse(warehouseCode));
    }

    /** IV-API-05 소속 확인 */
    @GetMapping("/tenancies/{tenancyCode}")
    public ApiResponse<TenancyResponse> getTenancy(@PathVariable String tenancyCode) {
        return ApiResponse.ok(warehouseQueryService.getTenancy(tenancyCode));
    }
}
