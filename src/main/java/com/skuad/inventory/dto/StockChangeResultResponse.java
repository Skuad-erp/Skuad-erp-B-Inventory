package com.skuad.inventory.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import com.skuad.inventory.domain.StockChange;
import com.skuad.inventory.domain.StockChangeType;

/**
 * IV-API-02 응답 (07 게시본). 항상 200.
 * - APPLIED: 반영됨, result = 처음 처리 결과(IV-API-01 응답에서 replayed만 뺀 것)
 * - NOT_APPLIED: 반영 안 됨(확정), result = null
 */
public record StockChangeResultResponse(Status status, Result result) {

    public enum Status { APPLIED, NOT_APPLIED }

    public record Result(
            StockChangeType changeType,
            String orderNo,
            String warehouseCode,
            String destinationWarehouseCode,
            LocalDate businessDate,
            OffsetDateTime processedAt,
            List<StockChangeResponse.LineResult> lines
    ) {
    }

    public static StockChangeResultResponse applied(StockChange change) {
        StockChangeResponse first = StockChangeResponse.of(change, false);   // 같은 변환을 다시 쓰고 replayed만 뺀다
        return new StockChangeResultResponse(Status.APPLIED, new Result(first.changeType(), first.orderNo(),
                first.warehouseCode(), first.destinationWarehouseCode(), first.businessDate(), first.processedAt(),
                first.lines()));
    }

    public static StockChangeResultResponse notApplied() {
        return new StockChangeResultResponse(Status.NOT_APPLIED, null);
    }
}
