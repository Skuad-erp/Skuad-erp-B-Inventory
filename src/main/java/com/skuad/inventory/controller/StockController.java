package com.skuad.inventory.controller;

import com.skuad.inventory.dto.SafetyStockUpdateRequest;
import com.skuad.inventory.dto.SingleStockResponse;
import com.skuad.inventory.dto.StockItemDetailResponse;
import com.skuad.inventory.dto.StockListItemResponse;
import com.skuad.inventory.dto.StockSearchRequest;
import com.skuad.inventory.dto.StockSummaryResponse;
import com.skuad.inventory.global.response.ApiResponse;
import com.skuad.inventory.global.response.PageResponse;
import com.skuad.inventory.global.security.LoginUser;
import com.skuad.inventory.service.StockSearchService;
import com.skuad.inventory.service.StockService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 재고 화면 API (Gateway 공개). 조회는 전원·지점은 자기 지점만(범위는 서비스), 안전재고 수정은 관리 권한(SecurityConfig). dev(토큰 없음)면 전체 */
@RestController
@RequestMapping("/api/stocks")
@RequiredArgsConstructor
public class StockController {

    private final StockSearchService stockSearchService;
    private final StockService stockService;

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

    /** ST-API-03 부품별 재고 상세. 고정 경로 items라 아래 /{warehouseCode}/{sku}보다 먼저 맞춰진다 */
    @GetMapping("/items/{sku}")
    public ApiResponse<StockItemDetailResponse> getItemDetail(@PathVariable String sku, @AuthenticationPrincipal Jwt token) {
        return ApiResponse.ok(stockSearchService.getItemDetail(sku, loginUser(token)));
    }

    /** ST-API-04 단건 재고 */
    @GetMapping("/{warehouseCode}/{sku}")
    public ApiResponse<SingleStockResponse> getSingle(@PathVariable String warehouseCode, @PathVariable String sku,
                                                      @AuthenticationPrincipal Jwt token) {
        return ApiResponse.ok(stockService.getSingle(warehouseCode, sku, loginUser(token)));
    }

    /** ST-API-05 창고별 안전재고 수정 */
    @PatchMapping("/{warehouseCode}/{sku}/safety-stock")
    public ApiResponse<StockListItemResponse> updateSafetyStock(@PathVariable String warehouseCode, @PathVariable String sku,
                                                                @Valid @RequestBody SafetyStockUpdateRequest request,
                                                                @AuthenticationPrincipal Jwt token) {
        return ApiResponse.ok(stockService.updateSafetyStock(warehouseCode, sku, request, loginUser(token)));
    }

    private static LoginUser loginUser(Jwt token) {
        return (token == null) ? null : LoginUser.from(token);
    }
}
