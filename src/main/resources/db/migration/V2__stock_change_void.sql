-- inventory-service — Flyway V2: 재고 변경 반영 막기 (IV-API-08, DEC-111·DEC-116)
-- 미반영으로 확정한 (주문번호, 처리 종류). 막은 뒤 같은 키의 재고 변경(IV-API-01)은 409 STOCK_CHANGE_VOIDED, 결과 조회(IV-API-02)는 VOIDED.
-- 막기는 되돌리지 않는다. 막기·변경·조회는 같은 키 advisory lock 안에서 순서가 정해져 둘이 함께 생길 수 없다
CREATE TABLE stock_change_void (
    order_no        VARCHAR(40)       NOT NULL,
    change_type     stock_change_type NOT NULL,
    caller_service  VARCHAR(30)       NOT NULL,   -- 막기를 요청한 서비스(검증된 client_id)
    voided_at       TIMESTAMPTZ       NOT NULL DEFAULT now(),
    CONSTRAINT pk_stock_change_void PRIMARY KEY (order_no, change_type),
    CONSTRAINT ck_void_order CHECK ((change_type = 'PO_RECEIVE' AND order_no LIKE 'PO-%')
    OR (change_type IN ('SO_SHIP', 'SO_ARRIVE') AND order_no LIKE 'SO-%'))
);
