package com.skuad.inventory.controller;

import java.net.URI;

import com.skuad.inventory.dto.WarehouseActivationRequest;
import com.skuad.inventory.dto.WarehouseCreateRequest;
import com.skuad.inventory.dto.WarehouseDetailResponse;
import com.skuad.inventory.dto.WarehouseListItemResponse;
import com.skuad.inventory.dto.WarehouseOptionResponse;
import com.skuad.inventory.dto.WarehouseSearchRequest;
import com.skuad.inventory.dto.WarehouseUpdateRequest;
import com.skuad.inventory.global.response.ApiResponse;
import com.skuad.inventory.global.response.ListResponse;
import com.skuad.inventory.global.response.PageResponse;
import com.skuad.inventory.global.security.LoginUser;
import com.skuad.inventory.service.WarehouseService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 창고 관리 API (Gateway 공개). 접근 조건(목록·상세·선택 목록 전원, 등록·수정·활성 전환 관리 권한)은 SecurityConfig */
@RestController
@RequestMapping("/api/warehouses")
@RequiredArgsConstructor
public class WarehouseController {

    private final WarehouseService warehouseService;

    /** WH-API-02 창고 목록 */
    @GetMapping
    public ApiResponse<PageResponse<WarehouseListItemResponse>> search(@Valid @ModelAttribute WarehouseSearchRequest request) {
        return ApiResponse.ok(warehouseService.search(request));
    }

    /** WH-API-06 재고 조회용 창고 선택 목록. /{warehouseCode}보다 먼저 맞춰진다(고정 경로 우선). dev(토큰 없음)면 전체 */
    @GetMapping("/options")
    public ApiResponse<ListResponse<WarehouseOptionResponse>> getOptions(@AuthenticationPrincipal Jwt token) {
        return ApiResponse.ok(warehouseService.getOptions(token == null ? null : LoginUser.from(token)));
    }

    /** WH-API-03 창고 상세 */
    @GetMapping("/{warehouseCode}")
    public ApiResponse<WarehouseDetailResponse> getDetail(@PathVariable String warehouseCode) {
        return ApiResponse.ok(warehouseService.getDetail(warehouseCode));
    }

    /** WH-API-01 창고 등록: 201 + Location(경로만, Gateway 뒤라 전체 주소는 쓰지 않음 — Item DEC-65와 같음) */
    @PostMapping
    public ResponseEntity<ApiResponse<WarehouseDetailResponse>> create(@Valid @RequestBody WarehouseCreateRequest request) {
        WarehouseDetailResponse created = warehouseService.create(request);
        return ResponseEntity.created(URI.create("/api/warehouses/" + created.code())).body(ApiResponse.ok(created));
    }

    /** WH-API-04 창고 수정 */
    @PatchMapping("/{warehouseCode}")
    public ApiResponse<WarehouseDetailResponse> update(@PathVariable String warehouseCode,
                                                       @Valid @RequestBody WarehouseUpdateRequest request) {
        return ApiResponse.ok(warehouseService.update(warehouseCode, request));
    }

    /** WH-API-05 창고 활성 전환. 응답은 전환 뒤 상세(이미 그 상태여도 200) */
    @PatchMapping("/{warehouseCode}/activation")
    public ApiResponse<WarehouseDetailResponse> changeActivation(@PathVariable String warehouseCode,
                                                                 @Valid @RequestBody WarehouseActivationRequest request) {
        return ApiResponse.ok(warehouseService.changeActivation(warehouseCode, request.active()));
    }
}
