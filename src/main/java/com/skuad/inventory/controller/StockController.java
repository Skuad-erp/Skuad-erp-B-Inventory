package com.skuad.inventory.controller;

import com.skuad.inventory.dto.StockListItemResponse;
import com.skuad.inventory.dto.StockSearchRequest;
import com.skuad.inventory.dto.StockSummaryResponse;
import com.skuad.inventory.global.response.ApiResponse;
import com.skuad.inventory.global.response.PageResponse;
import com.skuad.inventory.global.security.LoginUser;
import com.skuad.inventory.service.StockSearchService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 재고 화면 API (Gateway 공개). 전원 조회, 지점은 자기 지점만(범위는 서비스). dev(토큰 없음)면 전체 */
@RestController
@RequestMapping("/api/stocks")
@RequiredArgsConstructor
public class StockController {

    private final StockSearchService stockSearchService;

    /** ST-API-01 재고 목록 */
    @GetMapping
    public ApiResponse<PageResponse<StockListItemResponse>> search(@Valid @ModelAttribute StockSearchRequest request,
                                                                   @AuthenticationPrincipal Jwt token) {
        return ApiResponse.ok(stockSearchService.search(request, loginUser(token)));
    }

    /** ST-API-02 재고 화면 상단 지표 */
    @GetMapping("/summary")
    public ApiResponse<StockSummaryResponse> summarize(@AuthenticationPrincipal Jwt token) {
        return ApiResponse.ok(stockSearchService.summarize(loginUser(token)));
    }

    private static LoginUser loginUser(Jwt token) {
        return (token == null) ? null : LoginUser.from(token);
    }
}
