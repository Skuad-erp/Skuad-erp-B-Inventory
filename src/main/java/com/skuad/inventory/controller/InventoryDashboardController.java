package com.skuad.inventory.controller;

import com.skuad.inventory.dto.InventoryDashboardResponse;
import com.skuad.inventory.global.response.ApiResponse;
import com.skuad.inventory.service.InventoryDashboardService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 본사 대시보드 재고 지표 API (Gateway 공개). 본사 역할만(SecurityConfig) */
@RestController
@RequiredArgsConstructor
public class InventoryDashboardController {

    private final InventoryDashboardService inventoryDashboardService;

    /** KP-API-01 본사 대시보드 재고 지표 */
    @GetMapping("/api/inventory/dashboard")
    public ApiResponse<InventoryDashboardResponse> getDashboard() {
        return ApiResponse.ok(inventoryDashboardService.getDashboard());
    }
}
