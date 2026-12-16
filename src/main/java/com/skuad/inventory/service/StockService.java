package com.skuad.inventory.service;

import java.util.List;
import java.util.Map;

import com.skuad.inventory.domain.ItemErrorCode;
import com.skuad.inventory.domain.ItemSnapshot;
import com.skuad.inventory.domain.SafetyStockSource;
import com.skuad.inventory.domain.Stock;
import com.skuad.inventory.domain.StockErrorCode;
import com.skuad.inventory.domain.Warehouse;
import com.skuad.inventory.domain.WarehouseErrorCode;
import com.skuad.inventory.dto.SafetyStockUpdateRequest;
import com.skuad.inventory.dto.SingleStockResponse;
import com.skuad.inventory.dto.StockListItemResponse;
import com.skuad.inventory.global.error.BusinessException;
import com.skuad.inventory.global.security.LoginUser;
import com.skuad.inventory.global.util.CodeNormalizer;
import com.skuad.inventory.repository.ItemSnapshotRepository;
import com.skuad.inventory.repository.StockRepository;
import com.skuad.inventory.repository.StockSearchRepository;
import com.skuad.inventory.repository.WarehouseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * (창고, SKU) 한 칸 단위 재고 API: 단건 재고(ST-API-04)·창고별 안전재고 수정(ST-API-05).
 * 없는 창고·지점 사용자의 다른 창고는 404 WAREHOUSE_NOT_FOUND(존재를 숨김, 재고 목록과 같은 기준)
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class StockService {

    private final WarehouseRepository warehouseRepository;
    private final ItemSnapshotRepository itemSnapshotRepository;
    private final StockRepository stockRepository;
    private final StockSearchRepository stockSearchRepository;

    /**
     * ST-API-04 단건 재고(FR-ST-05). 재고 행이 없으면 현재고 0 · 부품 기본 안전재고 · ITEM_DEFAULT · version null(DEC-94).
     * 없는 부품은 404 ITEM_NOT_FOUND
     */
    public SingleStockResponse getSingle(String rawWarehouseCode, String rawSku, LoginUser user) {
        Warehouse warehouse = accessibleWarehouse(rawWarehouseCode, user);
        String sku = CodeNormalizer.normalize(rawSku);
        ItemSnapshot item = itemSnapshotRepository.findById(sku)
                .orElseThrow(() -> new BusinessException(ItemErrorCode.ITEM_NOT_FOUND, Map.of("sku", sku)));
        return stockRepository.findByWarehouseIdAndSku(warehouse.getId(), sku)
                .map(stock -> new SingleStockResponse(stock.getCurrentQuantity(),
                        stock.appliedSafetyStock(item.getDefaultSafetyStock()), stock.safetyStockSource(), stock.getVersion()))
                .orElseGet(() -> new SingleStockResponse(0, item.getDefaultSafetyStock(), SafetyStockSource.ITEM_DEFAULT, null));
    }

    /**
     * ST-API-05 창고별 안전재고 수정(FR-ST-06). 재고 수량이 아니라 이동 이력을 만들지 않고 version도 올리지 않는다(DEC-110).
     * 재고 행이 없으면 404 STOCK_NOT_FOUND. 응답은 바뀐 목록 한 줄(웹은 응답을 쓰지 않고 다시 불러옴)
     */
    @Transactional
    public StockListItemResponse updateSafetyStock(String rawWarehouseCode, String rawSku, SafetyStockUpdateRequest request,
                                                   LoginUser user) {
        Warehouse warehouse = accessibleWarehouse(rawWarehouseCode, user);
        String sku = CodeNormalizer.normalize(rawSku);
        Stock stock = stockRepository.findByWarehouseIdAndSku(warehouse.getId(), sku)
                .orElseThrow(() -> new BusinessException(StockErrorCode.STOCK_NOT_FOUND));
        stockRepository.updateSafetyStock(stock.getId(), request.safetyStock());
        return stockSearchRepository.findBySku(new StockSearchRepository.Scope(List.of(warehouse.getCode()), false), sku).get(0);
    }

    /** 창고를 찾고 소속 범위를 확인한다(NFR-05). user가 null이면 dev 프로필 → 전체 */
    private Warehouse accessibleWarehouse(String rawWarehouseCode, LoginUser user) {
        String code = CodeNormalizer.normalize(rawWarehouseCode);
        if (user != null && !user.canAccessWarehouse(code)) {
            throw new BusinessException(WarehouseErrorCode.WAREHOUSE_NOT_FOUND, Map.of("warehouseCode", code));
        }
        return warehouseRepository.findByCode(code).orElseThrow(() ->
                new BusinessException(WarehouseErrorCode.WAREHOUSE_NOT_FOUND, Map.of("warehouseCode", code)));
    }
}
