package com.skuad.inventory.controller;

import com.skuad.inventory.dto.StockAdjustmentDetailResponse;
import com.skuad.inventory.dto.StockAdjustmentRequest;
import com.skuad.inventory.dto.StockAdjustmentResponse;
import com.skuad.inventory.dto.StocktakeMatchRateRequest;
import com.skuad.inventory.dto.StocktakeMatchRateResponse;
import com.skuad.inventory.global.response.ApiResponse;
import com.skuad.inventory.global.security.LoginUser;
import com.skuad.inventory.service.StockAdjustmentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 재고 직접 조정 API (Gateway 공개, IV-02). 모두 관리 권한(ADMIN·HQ_MANAGER, SecurityConfig). dev(토큰 없음)면 실행자는 개발 사용자 */
@RestController
@RequestMapping("/api/stock-adjustments")
@RequiredArgsConstructor
public class StockAdjustmentController {

    private final StockAdjustmentService stockAdjustmentService;

    /** AD-API-01 재고 직접 조정 */
    @PostMapping
    public ApiResponse<StockAdjustmentResponse> adjust(@Valid @RequestBody StockAdjustmentRequest request,
                                                       @AuthenticationPrincipal Jwt token) {
        return ApiResponse.ok(stockAdjustmentService.adjust(request, (token == null) ? null : LoginUser.from(token)));
    }

    /** AD-API-03 실재고 일치율. 고정 경로라 아래 /{adjustmentNo}보다 먼저 맞춰진다 */
    @GetMapping("/stocktake-match-rate")
    public ApiResponse<StocktakeMatchRateResponse> matchRate(@Valid @ModelAttribute StocktakeMatchRateRequest request) {
        return ApiResponse.ok(stockAdjustmentService.matchRate(request));
    }

    /** AD-API-02 조정 결과 조회 */
    @GetMapping("/{adjustmentNo}")
    public ApiResponse<StockAdjustmentDetailResponse> getDetail(@PathVariable String adjustmentNo) {
        return ApiResponse.ok(stockAdjustmentService.getDetail(adjustmentNo));
    }
}
