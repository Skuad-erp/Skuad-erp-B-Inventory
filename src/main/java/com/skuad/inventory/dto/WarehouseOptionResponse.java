package com.skuad.inventory.dto;

import com.skuad.inventory.domain.Warehouse;
import com.skuad.inventory.domain.WarehouseType;

/** 재고 조회용 창고 선택 목록 한 줄 (WH-API-06). 소속 목록과 같은 규칙(DEC-105) */
public record WarehouseOptionResponse(String code, String name, WarehouseType type) {

    public static WarehouseOptionResponse from(Warehouse warehouse) {
        return new WarehouseOptionResponse(warehouse.getCode(), warehouse.getName(), warehouse.getType());
    }
}
