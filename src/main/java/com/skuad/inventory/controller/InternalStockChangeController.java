package com.skuad.inventory.controller;

import com.skuad.inventory.dto.StockChangeRequest;
import com.skuad.inventory.dto.StockChangeResponse;
import com.skuad.inventory.global.response.ApiResponse;
import com.skuad.inventory.service.StockChangeService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 재고 변경 내부 API. Gateway에 연결하지 않는다.
 * 허용 호출자(PO_RECEIVE = procurement, SO_SHIP·SO_ARRIVE = sales) 검사는 인증 이슈(간트 3.4.5)에서 붙인다.
 */
@RestController
@RequestMapping("/internal/inventory/stock-changes")
@RequiredArgsConstructor
public class InternalStockChangeController {

    private final StockChangeService stockChangeService;

    /** IV-API-01 재고 변경 (PO 입고·SO 출고·SO 도착) */
    @PostMapping
    public ApiResponse<StockChangeResponse> change(@Valid @RequestBody StockChangeRequest request) {
        return ApiResponse.ok(stockChangeService.change(request));
    }
}
