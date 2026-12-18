package com.skuad.inventory.domain;

/** 재고 조정 유형 (DB ENUM adjust_type, FR-AD-01): 증가 · 감소 · 실사 보정(입력값 = 최종 수량) */
public enum AdjustType {
    INCREASE,
    DECREASE,
    STOCKTAKE
}
