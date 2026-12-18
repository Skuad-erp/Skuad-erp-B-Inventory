package com.skuad.inventory.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import com.skuad.inventory.domain.StockChange;
import com.skuad.inventory.domain.StockChangeType;

/**
 * IV-API-02 응답 (07 게시본). 항상 200.
 * - APPLIED: 반영됨, result = 처음 처리 결과(IV-API-01 응답에서 replayed만 뺀 것)
 * - NOT_APPLIED: 조회 시점 기준 반영 안 됨, result = null. 아직 잠금을 잡기 전인 요청이 있다면 뒤에 반영될 수 있어 최종 미반영 보장은 아님(07 게시본 복구 규칙)
 * - VOIDED: 반영 막기(IV-API-08)로 미반영이 확정됨, result = null. 앞으로도 반영되지 않는다
 * 반영 막기(IV-API-08) 응답도 같은 모양(APPLIED 또는 VOIDED)
 */
public record StockChangeResultResponse(Status status, Result result) {

    public enum Status { APPLIED, NOT_APPLIED, VOIDED }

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

    public static StockChangeResultResponse voided() {
        return new StockChangeResultResponse(Status.VOIDED, null);
    }
}
