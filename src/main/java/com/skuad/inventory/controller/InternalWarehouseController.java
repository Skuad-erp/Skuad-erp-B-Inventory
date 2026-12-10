package com.skuad.inventory.controller;

import com.skuad.inventory.dto.InternalWarehouseResponse;
import com.skuad.inventory.dto.TenancyResponse;
import com.skuad.inventory.dto.WarehouseSearchResponse;
import com.skuad.inventory.global.response.ApiResponse;
import com.skuad.inventory.service.WarehouseQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 서비스 간 내부 API. Gateway에 연결하지 않는다.
 * 허용 호출자(IV-API-04: procurement·sales, IV-API-05: user-auth, IV-API-07: sales)는 SecurityConfig에서 검사한다.
 */
@RestController
@RequestMapping("/internal/inventory")
@RequiredArgsConstructor
public class InternalWarehouseController {

    private final WarehouseQueryService warehouseQueryService;

    /**
     * IV-API-07 지점명 검색. /warehouses/{warehouseCode}보다 먼저 맞춰진다(고정 경로가 변수 경로보다 우선).
     * 검색어가 없을 때도 형식 오류가 아닌 400 VALIDATION_ERROR를 주려고 required = false로 받고 서비스에서 검사한다
     */
    @GetMapping("/warehouses/search")
    public ApiResponse<WarehouseSearchResponse> searchBranches(@RequestParam(required = false) String keyword) {
        return ApiResponse.ok(warehouseQueryService.searchBranches(keyword));
    }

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
