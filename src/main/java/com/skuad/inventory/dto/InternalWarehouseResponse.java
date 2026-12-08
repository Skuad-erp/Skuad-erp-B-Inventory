package com.skuad.inventory.dto;

import com.skuad.inventory.domain.Warehouse;
import com.skuad.inventory.domain.WarehouseType;

/** IV-API-04 창고 조회 응답 (07 게시본). supplyWarehouse는 BRANCH만 있고 HQ 창고는 null */
public record InternalWarehouseResponse(
        String code,
        String name,
        WarehouseType type,
        boolean active,
        SupplyWarehouse supplyWarehouse
) {

    /** 담당 본사 창고. Sales는 active로 SO 담당 창고가 쓸 수 있는지 판단한다(FR-IF-06) */
    public record SupplyWarehouse(String code, String name, boolean active) {

        static SupplyWarehouse from(Warehouse warehouse) {
            return new SupplyWarehouse(warehouse.getCode(), warehouse.getName(), warehouse.isActive());
        }
    }

    /** @param supply 담당 본사 창고. 본사 창고면 null */
    public static InternalWarehouseResponse of(Warehouse warehouse, Warehouse supply) {
        return new InternalWarehouseResponse(
                warehouse.getCode(),
                warehouse.getName(),
                warehouse.getType(),
                warehouse.isActive(),
                (supply == null) ? null : SupplyWarehouse.from(supply)
        );
    }
}
