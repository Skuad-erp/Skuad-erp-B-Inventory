package com.skuad.inventory.service;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.skuad.inventory.client.ItemClient;
import com.skuad.inventory.client.ItemClient.ItemData;
import com.skuad.inventory.domain.ItemErrorCode;
import com.skuad.inventory.domain.ItemUnit;
import com.skuad.inventory.dto.ItemSnapshotRequest;
import com.skuad.inventory.dto.ItemSnapshotResponse;
import com.skuad.inventory.global.error.BusinessException;
import com.skuad.inventory.global.error.CommonErrorCode;
import com.skuad.inventory.global.util.CodeNormalizer;
import com.skuad.inventory.repository.ItemSnapshotWriter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 부품 사본 맞추기 (FR-IT-11·FR-IF-07, DEC-113). 사본은 세 길로 채운다:
 * 1) IV-API-06 — Item이 부품을 바꿀 때마다 보낸다(실패하면 Item이 재시도)
 * 2) 기동 맞춤 — Inventory가 뜰 때 IT-API-09 전체 목록으로(ItemSnapshotStartupSync)
 * 3) 원본 보충 — 재고 변경 때 사본에 없는 SKU를 IT-API-08로 바로 가져온다(fillMissing)
 * 모두 "원본 수정 시각이 더 최신일 때만" 반영한다(ItemSnapshotWriter)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ItemSnapshotService {

    private final ItemSnapshotWriter itemSnapshotWriter;
    private final ItemClient itemClient;

    /** IV-API-06 부품 사본 반영 */
    @Transactional
    public ItemSnapshotResponse apply(String rawSku, ItemSnapshotRequest request) {
        String sku = CodeNormalizer.normalize(rawSku);
        if (!CodeNormalizer.isValidSku(sku)) {
            throw new BusinessException(CommonErrorCode.VALIDATION_ERROR, Map.of("sku", "형식이 올바르지 않은 SKU입니다."));
        }
        boolean applied = itemSnapshotWriter.upsertIfNewer(sku, request.name().strip(), request.category().strip(),
                ItemUnit.valueOf(request.unit()), request.defaultSafetyStock(), request.active(), request.sourceUpdatedAt());
        return new ItemSnapshotResponse(sku, applied);
    }

    /**
     * 재고 변경 때 사본에 없는 SKU를 Item 원본(IT-API-08)에서 채운다(호출한 트랜잭션 안에서).
     * Item에도 없는 SKU는 404 ITEM_NOT_FOUND, Item을 부를 수 없으면 503 ITEM_SERVICE_UNAVAILABLE(재고 안 바뀜, 07 게시본).
     * 요청하지 않은 SKU가 응답에 섞여 와도 저장하지 않는다(이 재고 변경과 상관없는 사본이 함께 바뀌지 않게, PR #31 리뷰)
     */
    public void fillMissing(Collection<String> missingSkus) {
        List<ItemData> found;
        try {
            found = itemClient.lookup(missingSkus);
        } catch (ItemClient.ItemUnavailableException e) {
            log.warn("부품 사본 보충 실패: Item 일괄 조회를 부를 수 없음 skus={}", missingSkus, e);
            throw new BusinessException(ItemErrorCode.ITEM_SERVICE_UNAVAILABLE);
        }
        Set<String> requested = Set.copyOf(missingSkus);
        List<ItemData> relevant = found.stream().filter(item -> requested.contains(item.sku())).toList();
        relevant.forEach(this::save);
        Set<String> foundSkus = relevant.stream().map(ItemData::sku).collect(Collectors.toSet());
        List<String> stillMissing = missingSkus.stream().filter(sku -> !foundSkus.contains(sku)).sorted().toList();
        if (!stillMissing.isEmpty()) {
            throw new BusinessException(ItemErrorCode.ITEM_NOT_FOUND, Map.of("skus", stillMissing));
        }
    }

    /** 기동 맞춤·원본 보충에서 받은 부품 한 건을 사본에 반영 */
    public boolean save(ItemData item) {
        return itemSnapshotWriter.upsertIfNewer(item.sku(), item.name(), item.category(), item.unit(),
                item.defaultSafetyStock(), item.active(), item.updatedAt());
    }
}
