package com.skuad.inventory.controller;

import java.util.Map;

import com.skuad.inventory.domain.StockChangeType;
import com.skuad.inventory.dto.StockChangeRequest;
import com.skuad.inventory.dto.StockChangeResponse;
import com.skuad.inventory.dto.StockChangeResultResponse;
import com.skuad.inventory.global.error.BusinessException;
import com.skuad.inventory.global.response.ApiResponse;
import com.skuad.inventory.global.security.AuthErrorCode;
import com.skuad.inventory.global.security.ServiceJwtValidator;
import com.skuad.inventory.service.StockChangeResultService;
import com.skuad.inventory.service.StockChangeService;
import com.skuad.inventory.service.StockChangeVoidService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 재고 변경 내부 API. Gateway에 연결하지 않는다.
 * IV-API-01 재고 변경 · IV-API-02 결과 조회 · IV-API-08 반영 막기.
 * 경로 단위 허용 호출자(procurement·sales)는 SecurityConfig, 처리 종류별 호출자는 여기서 검사한다.
 */
@RestController
@RequestMapping("/internal/inventory/stock-changes")
@RequiredArgsConstructor
public class InternalStockChangeController {

    private final StockChangeService stockChangeService;
    private final StockChangeResultService stockChangeResultService;
    private final StockChangeVoidService stockChangeVoidService;

    /** IV-API-01 재고 변경 (PO 입고·SO 출고·SO 도착) */
    @PostMapping
    public ApiResponse<StockChangeResponse> change(@Valid @RequestBody StockChangeRequest request,
                                                   @AuthenticationPrincipal Jwt serviceToken) {
        requireCallerFor(StockChangeType.valueOf(request.changeType()), serviceToken);
        return ApiResponse.ok(stockChangeService.change(request));
    }

    /** IV-API-02 재고 변경 결과 조회. 처리 종류를 먼저 확인(400)하고, 그 처리 종류의 호출자인지 본다(403) */
    @GetMapping("/{orderNo}/{changeType}")
    public ApiResponse<StockChangeResultResponse> getResult(@PathVariable String orderNo, @PathVariable String changeType,
                                                            @AuthenticationPrincipal Jwt serviceToken) {
        StockChangeType type = StockChangeResultService.parseChangeType(changeType);
        requireCallerFor(type, serviceToken);
        return ApiResponse.ok(stockChangeResultService.getResult(orderNo, type));
    }

    /** IV-API-08 재고 변경 반영 막기. 결과 조회와 같은 순서로 처리 종류(400) → 호출자(403)를 본다 */
    @PostMapping("/{orderNo}/{changeType}/void")
    public ApiResponse<StockChangeResultResponse> voidChange(@PathVariable String orderNo, @PathVariable String changeType,
                                                             @AuthenticationPrincipal Jwt serviceToken) {
        StockChangeType type = StockChangeResultService.parseChangeType(changeType);
        requireCallerFor(type, serviceToken);
        String caller = (serviceToken == null) ? null : serviceToken.getClaimAsString(ServiceJwtValidator.CLIENT_ID);
        return ApiResponse.ok(stockChangeVoidService.voidChange(orderNo, type, caller));
    }

    /**
     * PO_RECEIVE는 procurement, SO_SHIP·SO_ARRIVE는 sales만 (07 게시본, 변경·조회 공통). 아니면 403 AUTH_ACCESS_DENIED.
     * dev 프로필(인증 없음)에서는 토큰이 없어 건너뛴다. 이 검사를 통과하므로 기록하는 caller_service는 client_id와 같다
     */
    private static void requireCallerFor(StockChangeType changeType, Jwt serviceToken) {
        if (serviceToken == null) {
            return;
        }
        String clientId = serviceToken.getClaimAsString(ServiceJwtValidator.CLIENT_ID);
        String expected = changeType.callerService();
        if (!expected.equals(clientId)) {
            throw new BusinessException(AuthErrorCode.AUTH_ACCESS_DENIED,
                    Map.of("changeType", changeType.name(), "allowedCaller", expected));
        }
    }
}
