package com.skuad.inventory.controller;

import com.skuad.inventory.dto.ItemSnapshotRequest;
import com.skuad.inventory.dto.ItemSnapshotResponse;
import com.skuad.inventory.global.response.ApiResponse;
import com.skuad.inventory.service.ItemSnapshotService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 부품 사본 반영 내부 API (호출자 item, SecurityConfig). Gateway에 연결하지 않는다 */
@RestController
@RequestMapping("/internal/inventory/item-snapshots")
@RequiredArgsConstructor
public class InternalItemSnapshotController {

    private final ItemSnapshotService itemSnapshotService;

    /** IV-API-06 부품 사본 반영. 같은 요청을 여러 번 보내도 결과가 같다 */
    @PutMapping("/{sku}")
    public ApiResponse<ItemSnapshotResponse> apply(@PathVariable String sku, @Valid @RequestBody ItemSnapshotRequest request) {
        return ApiResponse.ok(itemSnapshotService.apply(sku, request));
    }
}
