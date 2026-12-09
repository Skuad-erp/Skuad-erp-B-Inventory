package com.skuad.inventory.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.skuad.inventory.domain.ItemSnapshot;
import com.skuad.inventory.domain.SafetyStockSource;
import com.skuad.inventory.domain.Stock;
import com.skuad.inventory.domain.Warehouse;
import com.skuad.inventory.domain.WarehouseErrorCode;
import com.skuad.inventory.dto.StockAvailabilityRequest;
import com.skuad.inventory.dto.StockAvailabilityResponse;
import com.skuad.inventory.dto.StockAvailabilityResponse.AvailableItem;
import com.skuad.inventory.global.error.BusinessException;
import com.skuad.inventory.global.error.CommonErrorCode;
import com.skuad.inventory.global.util.CodeNormalizer;
import com.skuad.inventory.repository.ItemSnapshotRepository;
import com.skuad.inventory.repository.StockRepository;
import com.skuad.inventory.repository.WarehouseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 가용 재고 조회 (IV-API-03, FR-IF-05). Sales가 SO 승인 직전과 SO-02·SO-03 화면에서 부른다.
 * 승인 판단용 조회라 재고를 바꾸지 않는다. 실제 차감 직전 검사는 재고 변경(IV-API-01 SO_SHIP)이 다시 한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class StockQueryService {

    private final WarehouseRepository warehouseRepository;
    private final ItemSnapshotRepository itemSnapshotRepository;
    private final StockRepository stockRepository;

    public StockAvailabilityResponse getAvailability(StockAvailabilityRequest request) {
        Set<String> skus = normalizeSkus(request.skus());
        Warehouse warehouse = warehouseRepository.findByCode(CodeNormalizer.normalize(request.warehouseCode()))
                .orElseThrow(() -> new BusinessException(WarehouseErrorCode.WAREHOUSE_NOT_FOUND));

        // 부품 사본과 이 창고의 재고 행을 한 번씩만 조회해 SKU로 찾을 수 있게 맵으로 만든다
        Map<String, ItemSnapshot> snapshots = itemSnapshotRepository.findAllById(skus).stream()
                .collect(Collectors.toMap(ItemSnapshot::getSku, Function.identity()));
        Map<String, Stock> stocks = stockRepository.findByWarehouseIdAndSkuIn(warehouse.getId(), skus).stream()
                .collect(Collectors.toMap(Stock::getSku, Function.identity()));

        List<AvailableItem> items = new ArrayList<>();
        List<String> missingSkus = new ArrayList<>();
        for (String sku : skus) {   // TreeSet이라 SKU 오름차순
            ItemSnapshot snapshot = snapshots.get(sku);
            if (snapshot == null) {
                missingSkus.add(sku);
                continue;
            }
            Stock stock = stocks.get(sku);
            if (stock == null) {
                // 재고 행이 아직 없으면 현재고 0, 안전재고는 부품 기본값 (FR-ST-05·FR-IF-05)
                items.add(new AvailableItem(sku, 0, snapshot.getDefaultSafetyStock(), SafetyStockSource.ITEM_DEFAULT));
            } else {
                items.add(new AvailableItem(sku, stock.getCurrentQuantity(),
                        stock.appliedSafetyStock(snapshot.getDefaultSafetyStock()), stock.safetyStockSource()));
            }
        }
        return new StockAvailabilityResponse(warehouse.getCode(), warehouse.isActive(), items, missingSkus);
    }

    /** 정규화(trim + 대문자) 후 형식 검사. 틀린 SKU는 모두 모아 400으로 알려 주고, 같은 SKU는 하나로 합친다 */
    private static Set<String> normalizeSkus(List<String> rawSkus) {
        Set<String> skus = new TreeSet<>();
        List<String> invalidSkus = new ArrayList<>();
        for (String raw : rawSkus) {
            String sku = CodeNormalizer.normalize(raw);
            if (CodeNormalizer.isValidSku(sku)) {
                skus.add(sku);
            } else {
                invalidSkus.add(String.valueOf(raw));
            }
        }
        if (!invalidSkus.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION_ERROR,
                    Map.of("skus", "형식이 올바르지 않은 SKU: " + String.join(", ", invalidSkus)));
        }
        return skus;
    }
}
