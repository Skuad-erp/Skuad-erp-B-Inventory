package com.skuad.inventory.domain;

/** 이동 원장 사유 (DB ENUM movement_reason). REPAIR·EXCHANGE·INSPECTION은 현장 사용 사유(V3, OTHER는 조정과 같은 값) */
public enum MovementReason {
    PO_RECEIPT,
    SO_SHIPMENT,
    SO_ARRIVAL,
    MISSING_INBOUND,
    DAMAGED,
    STOCKTAKE,
    RETURNED,
    OTHER,
    INITIAL_STOCK,
    REPAIR,
    EXCHANGE,
    INSPECTION
}
