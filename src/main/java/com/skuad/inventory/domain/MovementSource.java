package com.skuad.inventory.domain;

/** 이동 원장 출처 (DB ENUM movement_source): PO·SO 번호, 조정 번호, 현장 사용 번호(USE, V3), 초기 재고 */
public enum MovementSource {
    PO,
    SO,
    ADJ,
    SEED,
    USE
}
