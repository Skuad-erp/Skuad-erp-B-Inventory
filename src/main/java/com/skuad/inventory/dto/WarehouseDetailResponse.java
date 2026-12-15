    package com.skuad.inventory.dto;

import com.skuad.inventory.domain.Warehouse;
import com.skuad.inventory.domain.WarehouseType;

/** 창고 상세 (WH-API-01 등록·03 상세·04 수정 응답). 목록 한 줄 + 동시 수정 확인용 version */
public record WarehouseDetailResponse(
        String code,
        String name,
        WarehouseType type,
        WarehouseListItemResponse.SupplyWarehouse supplyWarehouse,
        String address,
        boolean active,
        long version
) {

    /** @param supply 담당 본사 창고. 본사 창고면 null */
    public static WarehouseDetailResponse of(Warehouse warehouse, Warehouse supply) {
        return new WarehouseDetailResponse(warehouse.getCode(), warehouse.getName(), warehouse.getType(),
                (supply == null) ? null : new WarehouseListItemResponse.SupplyWarehouse(supply.getCode(), supply.getName()),
                warehouse.getAddress(), warehouse.isActive(), warehouse.getVersion());
    }
}
