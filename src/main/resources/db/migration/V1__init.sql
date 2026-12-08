-- inventory-service — Flyway V1 (PostgreSQL 17)
-- 기준: 팀 확정 요구사항, Item·Inventory ERD v0.3 (주문번호 40자·사번 32자: Procurement·Sales ERD와 맞춤)
-- 한글 정렬·검색 칼럼은 COLLATE pg_c_utf8: 코드 순서(가나다) 정렬 + 유니코드 lower() (Item V2와 같은 이유)

-- ===== ENUM 타입 =====
CREATE TYPE item_unit         AS ENUM ('EA', 'SET', 'L', 'BOX');            -- item_db와 같은 값(DB가 달라 각각 정의)
CREATE TYPE warehouse_type    AS ENUM ('HQ', 'BRANCH');
CREATE TYPE stock_change_type AS ENUM ('PO_RECEIVE', 'SO_SHIP', 'SO_ARRIVE');
CREATE TYPE movement_type     AS ENUM ('INBOUND', 'OUTBOUND', 'ADJUST');
CREATE TYPE movement_reason   AS ENUM ('PO_RECEIPT', 'SO_SHIPMENT', 'SO_ARRIVAL',
                                       'MISSING_INBOUND', 'DAMAGED', 'STOCKTAKE', 'RETURNED', 'OTHER',
                                       'INITIAL_STOCK');
CREATE TYPE movement_source   AS ENUM ('PO', 'SO', 'ADJ', 'SEED');
CREATE TYPE adjust_type       AS ENUM ('INCREASE', 'DECREASE', 'STOCKTAKE');
CREATE TYPE adjust_reason     AS ENUM ('MISSING_INBOUND', 'DAMAGED', 'STOCKTAKE', 'RETURNED', 'OTHER');

-- ===== 창고 = 소속 명단 (FR-WH-01~04, FR-TN-01~02) =====
CREATE TABLE warehouse (
    id                     BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code                   VARCHAR(20)    NOT NULL,
    name                   VARCHAR(50)    COLLATE pg_c_utf8 NOT NULL,
    type                   warehouse_type NOT NULL,
    address                VARCHAR(200),
    supply_warehouse_code  VARCHAR(20),
    active                 BOOLEAN        NOT NULL DEFAULT TRUE,
    version                BIGINT         NOT NULL DEFAULT 0,
    created_at             TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT uk_warehouse_code   UNIQUE (code),
    CONSTRAINT ck_warehouse_code   CHECK (code ~ '^WH-(HQ|BR)-[0-9]{3,}$'),
    CONSTRAINT ck_warehouse_prefix CHECK ((type = 'HQ' AND code LIKE 'WH-HQ-%') OR (type = 'BRANCH' AND code LIKE 'WH-BR-%')),
    CONSTRAINT ck_warehouse_supply CHECK ((type = 'HQ' AND supply_warehouse_code IS NULL)
                                       OR (type = 'BRANCH' AND supply_warehouse_code IS NOT NULL)),
    CONSTRAINT ck_warehouse_name   CHECK (char_length(btrim(name)) BETWEEN 1 AND 50),
    CONSTRAINT fk_warehouse_supply FOREIGN KEY (supply_warehouse_code) REFERENCES warehouse (code)
);
CREATE INDEX idx_warehouse_type_active ON warehouse (type, active);
CREATE INDEX idx_warehouse_supply      ON warehouse (supply_warehouse_code);

-- ===== 부품 사본 (FR-IF-07, D-11 채택) =====
CREATE TABLE item_snapshot (
    sku                   VARCHAR(50)  PRIMARY KEY,
    name                  VARCHAR(100) COLLATE pg_c_utf8 NOT NULL,
    category              VARCHAR(50)  COLLATE pg_c_utf8 NOT NULL,
    unit                  item_unit    NOT NULL,
    default_safety_stock  INTEGER      NOT NULL,
    active                BOOLEAN      NOT NULL,
    source_updated_at     TIMESTAMPTZ  NOT NULL,   -- Item의 updated_at. 더 오래된 동기화는 무시
    synced_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_snapshot_safety CHECK (default_safety_stock >= 0)
);
CREATE INDEX idx_snapshot_name ON item_snapshot (name);

-- ===== 재고: (창고, 부품)당 1행 (COM-02, FR-ST-01~07) =====
CREATE TABLE stock (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    warehouse_id      BIGINT       NOT NULL REFERENCES warehouse (id),
    sku               VARCHAR(50)  NOT NULL REFERENCES item_snapshot (sku),
    current_qty       INTEGER      NOT NULL DEFAULT 0,
    safety_stock      INTEGER,                     -- NULL이면 item_snapshot.default_safety_stock 적용 (D-21)
    location          VARCHAR(20),                 -- 조회용 문자열 (D-22)
    last_adjusted_at  TIMESTAMPTZ,                 -- 직접 조정(IV-02)·실사 때만 갱신
    version           BIGINT       NOT NULL DEFAULT 0,  -- 조정·입출고 모두 증가 (FR-AD-04)
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_stock_wh_sku  UNIQUE (warehouse_id, sku),
    CONSTRAINT ck_stock_current CHECK (current_qty >= 0),
    CONSTRAINT ck_stock_safety  CHECK (safety_stock IS NULL OR safety_stock >= 0)
);
CREATE INDEX idx_stock_sku    ON stock (sku);
CREATE INDEX idx_stock_wh_qty ON stock (warehouse_id, current_qty);

-- ===== 재고 변경 요청 = 멱등 기록 (FR-IF-01~04, D-17) =====
-- 성공한 요청만 저장된다(실패는 트랜잭션 롤백). 행이 있으면 '반영됨', 없으면 '미반영'.
CREATE TABLE stock_change (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    change_type        stock_change_type NOT NULL,
    order_no           VARCHAR(40)  NOT NULL,     -- PO-2026-0004 / SO-2026-0004
    warehouse_code     VARCHAR(20)  NOT NULL REFERENCES warehouse (code),  -- 대상 창고
    destination_code   VARCHAR(20)  REFERENCES warehouse (code),           -- SO_SHIP의 수령 지점
    business_date      DATE         NOT NULL,     -- 입고일·출고일·도착일(업무 날짜)
    actor_employee_no  VARCHAR(32)  NOT NULL,
    actor_name         VARCHAR(50)  NOT NULL,
    caller_service     VARCHAR(30)  NOT NULL,
    processed_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uk_stock_change_order UNIQUE (order_no, change_type),
    CONSTRAINT ck_change_order  CHECK ((change_type = 'PO_RECEIVE' AND order_no LIKE 'PO-%')
                                    OR (change_type IN ('SO_SHIP', 'SO_ARRIVE') AND order_no LIKE 'SO-%')),
    CONSTRAINT ck_change_dest   CHECK ((change_type = 'SO_SHIP') = (destination_code IS NOT NULL))
);
CREATE INDEX idx_change_dest ON stock_change (destination_code, change_type);

CREATE TABLE stock_change_line (
    stock_change_id  BIGINT      NOT NULL REFERENCES stock_change (id),
    line_no          INTEGER     NOT NULL,
    sku              VARCHAR(50) NOT NULL REFERENCES item_snapshot (sku),
    quantity         INTEGER     NOT NULL,        -- SO_ARRIVE만 0 허용(앱 검증)
    quantity_after   INTEGER,                     -- 수량 0으로 건너뛴 라인은 NULL
    PRIMARY KEY (stock_change_id, line_no),
    CONSTRAINT uk_change_line_sku UNIQUE (stock_change_id, sku),
    CONSTRAINT ck_line_no   CHECK (line_no BETWEEN 1 AND 100),
    CONSTRAINT ck_line_qty  CHECK (quantity >= 0),
    CONSTRAINT ck_line_after CHECK (quantity_after IS NULL OR quantity_after >= 0)
);

-- ===== 재고 조정 기록 (FR-AD-01~05) =====
CREATE TABLE stock_adjustment (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    adjustment_no      VARCHAR(20)   NOT NULL,    -- ADJ-2026-0001 (D-13)
    warehouse_id       BIGINT        NOT NULL REFERENCES warehouse (id),
    sku                VARCHAR(50)   NOT NULL REFERENCES item_snapshot (sku),
    adjust_type        adjust_type   NOT NULL,
    requested_qty      INTEGER       NOT NULL,    -- 증감 수량 또는 실사 최종 수량
    before_qty         INTEGER       NOT NULL,
    after_qty          INTEGER       NOT NULL,
    reason             adjust_reason NOT NULL,
    memo               VARCHAR(500),
    actor_employee_no  VARCHAR(32)   NOT NULL,
    actor_name         VARCHAR(50)   NOT NULL,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uk_adjustment_no UNIQUE (adjustment_no),
    CONSTRAINT ck_adj_no     CHECK (adjustment_no ~ '^ADJ-[0-9]{4}-[0-9]{4,}$'),
    CONSTRAINT ck_adj_qty    CHECK ((adjust_type = 'STOCKTAKE' AND requested_qty BETWEEN 0 AND 1000000)
                                 OR (adjust_type <> 'STOCKTAKE' AND requested_qty BETWEEN 1 AND 1000000)),
    CONSTRAINT ck_adj_before CHECK (before_qty >= 0),
    CONSTRAINT ck_adj_after  CHECK (after_qty >= 0),
    CONSTRAINT ck_adj_memo   CHECK (reason <> 'OTHER' OR (memo IS NOT NULL AND btrim(memo) <> ''))
);
CREATE INDEX idx_adj_created      ON stock_adjustment (created_at);              -- 최근 7일 조정 건수
CREATE INDEX idx_adj_type_created ON stock_adjustment (adjust_type, created_at); -- 실사 일치율
CREATE INDEX idx_adj_wh_created   ON stock_adjustment (warehouse_id, created_at);

-- 연도별 채번 (D-13): SELECT … FOR UPDATE로 증가, 조정과 같은 트랜잭션
CREATE TABLE adjustment_sequence (
    year     INTEGER PRIMARY KEY,
    last_no  INTEGER NOT NULL DEFAULT 0,
    CONSTRAINT ck_seq_no CHECK (last_no >= 0)
);

-- ===== 재고 이동 원장 (FR-MV-01~04) — append-only =====
CREATE TABLE stock_movement (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    warehouse_id       BIGINT          NOT NULL REFERENCES warehouse (id),
    sku                VARCHAR(50)     NOT NULL REFERENCES item_snapshot (sku),
    delta              INTEGER         NOT NULL,
    qty_after          INTEGER         NOT NULL,
    movement_type      movement_type   NOT NULL,
    reason             movement_reason NOT NULL,
    source_type        movement_source NOT NULL,
    source_no          VARCHAR(40),               -- PO·SO·ADJ 번호, SEED는 NULL
    stock_change_id    BIGINT REFERENCES stock_change (id),
    adjustment_id      BIGINT REFERENCES stock_adjustment (id),
    memo               VARCHAR(500),
    actor_employee_no  VARCHAR(32)     NOT NULL,  -- SEED는 'SYSTEM'
    actor_name         VARCHAR(50)     NOT NULL,
    occurred_at        TIMESTAMPTZ     NOT NULL DEFAULT now(),
    CONSTRAINT ck_mv_delta  CHECK (delta <> 0),
    CONSTRAINT ck_mv_after  CHECK (qty_after >= 0),
    CONSTRAINT ck_mv_sign   CHECK ((movement_type = 'INBOUND' AND delta > 0)
                                OR (movement_type = 'OUTBOUND' AND delta < 0)
                                OR  movement_type = 'ADJUST'),
    CONSTRAINT ck_mv_source CHECK (
           (source_type IN ('PO', 'SO') AND stock_change_id IS NOT NULL AND adjustment_id IS NULL AND source_no IS NOT NULL)
        OR (source_type = 'ADJ'  AND adjustment_id IS NOT NULL AND stock_change_id IS NULL AND source_no IS NOT NULL)
        OR (source_type = 'SEED' AND adjustment_id IS NULL AND stock_change_id IS NULL AND source_no IS NULL)),
    CONSTRAINT uk_mv_change_sku UNIQUE (stock_change_id, sku),
    CONSTRAINT uk_mv_adjustment UNIQUE (adjustment_id)
);
CREATE INDEX idx_mv_wh_time     ON stock_movement (warehouse_id, occurred_at DESC);
CREATE INDEX idx_mv_sku_time    ON stock_movement (sku, occurred_at DESC);
CREATE INDEX idx_mv_type_time   ON stock_movement (movement_type, occurred_at);
CREATE INDEX idx_mv_source      ON stock_movement (source_type, source_no);
-- 초기 재고 원장(SEED)은 (창고, 부품)당 한 건만: 시드가 다시 돌아도 기초 원장이 두 번 쌓이지 않게 DB가 막는다
CREATE UNIQUE INDEX uk_mv_seed_once ON stock_movement (warehouse_id, sku) WHERE source_type = 'SEED';

-- append-only 강제: UPDATE·DELETE 차단
CREATE FUNCTION forbid_movement_change() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'stock_movement is append-only';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_movement_append_only
    BEFORE UPDATE OR DELETE ON stock_movement
    FOR EACH ROW EXECUTE FUNCTION forbid_movement_change();
