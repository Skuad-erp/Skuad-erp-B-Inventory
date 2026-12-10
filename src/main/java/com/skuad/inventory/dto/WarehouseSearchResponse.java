package com.skuad.inventory.dto;

import java.util.List;

/** IV-API-07 응답: 이름이 일치하는 지점 코드 (오름차순, 없으면 빈 배열) */
public record WarehouseSearchResponse(List<String> warehouseCodes) {
}
