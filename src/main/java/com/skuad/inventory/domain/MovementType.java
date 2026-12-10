package com.skuad.inventory.domain;

/** 이동 원장 유형 (DB ENUM movement_type, FR-MV-01). 현장 사용 FIELD_USE는 현장 출고 이슈에서 V2로 추가 */
public enum MovementType {
    INBOUND,
    OUTBOUND,
    ADJUST
}
