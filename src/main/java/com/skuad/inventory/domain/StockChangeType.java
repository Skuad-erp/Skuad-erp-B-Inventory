package com.skuad.inventory.domain;

/** 재고 변경 처리 종류 (DB ENUM stock_change_type, FR-IF-01). 입고·도착은 가산, 출고는 차감 */
public enum StockChangeType {
    PO_RECEIVE,
    SO_SHIP,
    SO_ARRIVE;

    /** 대상 창고가 가져야 하는 유형 (D-24): 입고·출고는 본사 창고, 도착은 지점 창고 */
    // this는 메서드를 부른 주체를 가리킨다
    public WarehouseType targetWarehouseType() {
        return (this == SO_ARRIVE) ? WarehouseType.BRANCH : WarehouseType.HQ;
    }

    public boolean isDeduction() {
        return this == SO_SHIP;
    }

    /** 주문번호 접두어: PO 입고는 PO-, SO 출고·도착은 SO- */
    public String orderNoPrefix() {
        return (this == PO_RECEIVE) ? "PO-" : "SO-";
    }

    /** 이 처리를 부를 수 있는 서비스. v0은 이 값을 caller_service에 기록하고, 인증 이슈에서 검증된 client_id로 바꾼다 */
    public String callerService() {
        return (this == PO_RECEIVE) ? "procurement" : "sales";
    }
}
