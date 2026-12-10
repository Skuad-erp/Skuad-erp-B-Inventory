package com.skuad.inventory.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;

import com.skuad.inventory.domain.StockChange;
import com.skuad.inventory.domain.StockChangeType;

/**
 * IV-API-01 응답 (07 게시본). replayed = 같은 키의 재요청이라 처음 결과를 그대로 돌려준 경우 true.
 * lines는 lineNo 오름차순, quantityAfter는 처리 후 대상 창고 현재고(수량 0으로 건너뛴 라인은 null).
 */
public record StockChangeResponse(
        StockChangeType changeType,
        String orderNo,
        String warehouseCode,
        String destinationWarehouseCode,
        LocalDate businessDate,
        OffsetDateTime processedAt,
        boolean replayed,
        List<LineResult> lines
) {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    public record LineResult(int lineNo, String sku, int quantity, Integer quantityAfter) {
    }

    public static StockChangeResponse of(StockChange change, boolean replayed) {
        return new StockChangeResponse(
                change.getChangeType(),
                change.getOrderNo(),
                change.getWarehouseCode(),
                change.getDestinationCode(),
                change.getBusinessDate(),
                change.getProcessedAt().atZone(SEOUL).toOffsetDateTime(),
                replayed,
                change.getLines().stream()
                        .map(line -> new LineResult(line.getLineNo(), line.getSku(), line.getQuantity(), line.getQuantityAfter()))
                        .toList()
        );
    }
}
