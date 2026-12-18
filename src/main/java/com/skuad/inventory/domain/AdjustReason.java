package com.skuad.inventory.domain;

/** 재고 조정 사유 (DB ENUM adjust_reason, FR-AD-01). 이동 원장 사유(MovementReason)에 같은 이름으로 들어간다 */
public enum AdjustReason {
    MISSING_INBOUND,
    DAMAGED,
    STOCKTAKE,
    RETURNED,
    OTHER
}
