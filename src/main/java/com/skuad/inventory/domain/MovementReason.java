package com.skuad.inventory.domain;

/** 이동 원장 사유 (DB ENUM movement_reason) */
public enum MovementReason {
    PO_RECEIPT,
    SO_SHIPMENT,
    SO_ARRIVAL,
    MISSING_INBOUND,
    DAMAGED,
    STOCKTAKE,
    RETURNED,
    OTHER,
    INITIAL_STOCK
}
