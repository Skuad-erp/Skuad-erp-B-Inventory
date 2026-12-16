package com.skuad.inventory.dto;

import java.util.List;

import com.skuad.inventory.domain.ItemSnapshot;
import com.skuad.inventory.domain.ItemUnit;
import com.skuad.inventory.domain.SafetyStockSource;
import com.skuad.inventory.domain.StockStatus;

/**
 * 부품별 재고 상세 (ST-API-03, FR-ST-04) — 웹 IV-01 오른쪽 패널. 부품 정보 + 조회 범위 안 창고별 재고 + 최근 이동 5건.
 * 칸 이름은 웹 코드와 맞춤(DEC-109·110). 창고 줄은 현재고 많은 순 → 창고 코드
 */
public record StockItemDetailResponse(
        String sku,
        String itemName,
        String category,
        ItemUnit unit,
        boolean itemActive,
        List<WarehouseStock> warehouses,
        List<RecentMovementResponse> recentMovements
) {

    /** 창고별 재고 한 줄 = 목록 한 줄에서 부품 정보를 뺀 것(재고 칸 이름은 목록과 같음, DEC-94) */
    public record WarehouseStock(
            String warehouseCode,
            String warehouseName,
            String location,
            int currentQuantity,
            int safetyStock,
            SafetyStockSource safetyStockSource,
            StockStatus status
    ) {
        public static WarehouseStock from(StockListItemResponse row) {
            return new WarehouseStock(row.warehouseCode(), row.warehouseName(), row.location(), row.currentQuantity(),
                    row.safetyStock(), row.safetyStockSource(), row.status());
        }
    }

    public static StockItemDetailResponse of(ItemSnapshot item, List<StockListItemResponse> rows,
                                             List<RecentMovementResponse> recentMovements) {
        return new StockItemDetailResponse(item.getSku(), item.getName(), item.getCategory(), item.getUnit(), item.isActive(),
                rows.stream().map(WarehouseStock::from).toList(), recentMovements);
    }
}
