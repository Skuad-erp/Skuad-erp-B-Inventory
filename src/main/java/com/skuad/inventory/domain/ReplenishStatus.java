package com.skuad.inventory.domain;

/**
 * 현장 사용 뒤 자동 발주 상태 (DB ENUM replenish_status, DEC-92·95).
 * NOT_NEEDED 안전재고 이상 · CREATED 새 SO · EXISTING 진행 중 SO에 연결 · PENDING 결과 모름(재시도 중) ·
 * FAILED 주문 미생성 확정(Sales 업무 오류) · CHECK_REQUIRED 재시도를 다 써도 모름 등 운영 확인 필요(모바일에는 PENDING으로 보임)
 */
public enum ReplenishStatus {
    NOT_NEEDED,
    CREATED,
    EXISTING,
    PENDING,
    FAILED,
    CHECK_REQUIRED;

    /** 모바일 응답에 보일 상태: 확인 필요는 PENDING(아직 결과 모름)으로 */
    public ReplenishStatus forClient() {
        return (this == CHECK_REQUIRED) ? PENDING : this;
    }
}
