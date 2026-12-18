package com.skuad.inventory.domain;

/** 이동 원장 유형 (DB ENUM movement_type, FR-MV-01). FIELD_USE = 현장 사용 출고(V3, US-API-01) */
public enum MovementType {
    INBOUND,
    OUTBOUND,
    ADJUST,
    FIELD_USE
}
