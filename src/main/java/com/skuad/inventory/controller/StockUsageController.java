package com.skuad.inventory.controller;

import com.skuad.inventory.dto.StockUsageRequest;
import com.skuad.inventory.dto.StockUsageResponse;
import com.skuad.inventory.global.response.ApiResponse;
import com.skuad.inventory.global.security.LoginUser;
import com.skuad.inventory.service.StockUsageService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 현장 사용 출고 API (Gateway 공개, 모바일 M-SCAN-OUT). 지점장·지점 직원만(SecurityConfig, DEC-96). dev(토큰 없음)면 시연 계정 BR002 */
@RestController
@RequestMapping("/api/stock-usages")
@RequiredArgsConstructor
public class StockUsageController {

    private final StockUsageService stockUsageService;

    /** US-API-01 현장 사용 출고 */
    @PostMapping
    public ApiResponse<StockUsageResponse> register(@Valid @RequestBody StockUsageRequest request,
                                                    @AuthenticationPrincipal Jwt token) {
        return ApiResponse.ok(stockUsageService.register(request, (token == null) ? null : LoginUser.from(token)));
    }
}
