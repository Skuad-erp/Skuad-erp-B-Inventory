package com.skuad.inventory.domain;

/** 소속 유형. 본사(HQ, 코드도 "HQ") 또는 지점(BRANCH, 코드 = 지점 창고 코드). 창고 유형 HQ(본사 권역 창고)와는 다른 뜻이다 */
public enum TenancyType {
    HQ,
    BRANCH
}
