package com.skuad.inventory.domain;

/** 현장 사용 사유 (DB ENUM usage_reason, DEC-95 D-1): 수리 · 교환 · 검사 · 기타(메모 필수). 이동 원장 사유에 같은 이름으로 들어간다 */
public enum UsageReason {
    REPAIR,
    EXCHANGE,
    INSPECTION,
    OTHER
}
