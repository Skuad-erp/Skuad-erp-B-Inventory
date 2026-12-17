package com.skuad.inventory.dto;

/** 부품 사본 반영 결과 (IV-API-06). applied=false면 지금 사본이 같거나 더 최신이라 그대로 둠(성공 응답) */
public record ItemSnapshotResponse(String sku, boolean applied) {
}
