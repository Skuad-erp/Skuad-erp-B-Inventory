package com.skuad.inventory.dto;

import com.skuad.inventory.domain.Warehouse;
import com.skuad.inventory.domain.WarehouseType;

/** 창고 목록의 한 줄 (WH-API-02, FR-WH-02). supplyWarehouse는 지점만, 본사 창고는 null */
public record WarehouseListItemResponse(
        String code,
        String name,
        WarehouseType type,
        SupplyWarehouse supplyWarehouse,
        String address,
        boolean active
) {

    /** 담당 본사 창고 (코드·이름) */
    public record SupplyWarehouse(String code, String name) {
    }

    /** @param supply 담당 본사 창고. 본사 창고면 null */
    public static WarehouseListItemResponse of(Warehouse warehouse, Warehouse supply) {
        return new WarehouseListItemResponse(warehouse.getCode(), warehouse.getName(), warehouse.getType(),
                (supply == null) ? null : new SupplyWarehouse(supply.getCode(), supply.getName()),
                warehouse.getAddress(), warehouse.isActive());
    }
}
