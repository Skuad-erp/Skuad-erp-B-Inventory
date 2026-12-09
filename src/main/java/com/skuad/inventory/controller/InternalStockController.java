package com.skuad.inventory.controller;

import com.skuad.inventory.dto.StockAvailabilityRequest;
import com.skuad.inventory.dto.StockAvailabilityResponse;
import com.skuad.inventory.global.response.ApiResponse;
import com.skuad.inventory.service.StockQueryService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 재고 내부 API. Gateway에 연결하지 않는다. 허용 호출자(sales) 검사는 인증 이슈(간트 3.4.5)에서 붙인다 */
@RestController
@RequestMapping("/internal/inventory/stocks")
@RequiredArgsConstructor
public class InternalStockController {

    private final StockQueryService stockQueryService;

    /** IV-API-03 가용 재고 조회 */
    @PostMapping("/availability")
    public ApiResponse<StockAvailabilityResponse> getAvailability(@Valid @RequestBody StockAvailabilityRequest request) {
        return ApiResponse.ok(stockQueryService.getAvailability(request));
    }
}
