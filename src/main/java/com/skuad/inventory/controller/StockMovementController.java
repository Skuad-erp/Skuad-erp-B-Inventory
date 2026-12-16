package com.skuad.inventory.controller;

import com.skuad.inventory.dto.MovementListItemResponse;
import com.skuad.inventory.dto.MovementSearchRequest;
import com.skuad.inventory.global.response.ApiResponse;
import com.skuad.inventory.global.response.PageResponse;
import com.skuad.inventory.global.security.LoginUser;
import com.skuad.inventory.service.MovementSearchService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 재고 이동 이력 API (Gateway 공개). 전원, 지점은 자기 지점만(범위는 서비스). dev(토큰 없음)면 전체 */
@RestController
@RequestMapping("/api/stock-movements")
@RequiredArgsConstructor
public class StockMovementController {

    private final MovementSearchService movementSearchService;

    /** MV-API-01 재고 이동 이력 목록 */
    @GetMapping
    public ApiResponse<PageResponse<MovementListItemResponse>> search(@Valid @ModelAttribute MovementSearchRequest request,
                                                                      @AuthenticationPrincipal Jwt token) {
        return ApiResponse.ok(movementSearchService.search(request, token == null ? null : LoginUser.from(token)));
    }
}
