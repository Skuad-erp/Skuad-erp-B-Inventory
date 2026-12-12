package com.skuad.inventory.controller;

import com.skuad.inventory.dto.TenancyResponse;
import com.skuad.inventory.global.response.ApiResponse;
import com.skuad.inventory.global.response.ListResponse;
import com.skuad.inventory.service.WarehouseQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 소속 API (Gateway 공개). 접근 조건(전원, ACTIVE)은 SecurityConfig */
@RestController
@RequestMapping("/api/tenancies")
@RequiredArgsConstructor
public class TenancyController {

    private final WarehouseQueryService warehouseQueryService;

    /** TN-API-01 소속 목록. 페이지 없이 {items, totalCount} (DEC-105) */
    @GetMapping
    public ApiResponse<ListResponse<TenancyResponse>> getTenancies(
            @RequestParam(defaultValue = "false") boolean includeInactive) {
        return ApiResponse.ok(ListResponse.of(warehouseQueryService.getTenancies(includeInactive)));
    }
}
