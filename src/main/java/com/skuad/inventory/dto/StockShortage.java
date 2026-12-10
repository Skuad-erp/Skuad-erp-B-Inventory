package com.skuad.inventory.dto;

/** 409 STOCK_INSUFFICIENT의 details.lines 한 줄: 요청량보다 현재고가 적은 라인 */
public record StockShortage(int lineNo, String sku, int requestedQuantity, int currentQuantity) {
}
