-- inventory-service — Flyway V4: 현장 사용 출고 기록과 자동 발주 상태 (US-API-01, SO-API-12 호출, DEC-92·95·114)

CREATE TYPE usage_reason     AS ENUM ('REPAIR', 'EXCHANGE', 'INSPECTION', 'OTHER');
-- 자동 발주 상태. CHECK_REQUIRED(확인 필요)는 모바일에 PENDING으로 보인다
CREATE TYPE replenish_status AS ENUM ('NOT_NEEDED', 'CREATED', 'EXISTING', 'PENDING', 'FAILED', 'CHECK_REQUIRED');

-- 현장 사용 출고 1건 = 1행. 같은 requestId는 한 번만 반영한다(재요청은 이 행으로 응답)
CREATE TABLE stock_usage (
    id                    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    usage_no              VARCHAR(20)      NOT NULL,   -- USE-2026-0001
    request_id            UUID             NOT NULL,   -- 모바일이 "출고 등록" 때 만든 값, 재시도는 같은 값
    warehouse_id          BIGINT           NOT NULL REFERENCES warehouse (id),
    sku                   VARCHAR(50)      NOT NULL REFERENCES item_snapshot (sku),
    quantity              INTEGER          NOT NULL,
    reason                usage_reason     NOT NULL,
    memo                  VARCHAR(200),
    before_qty            INTEGER          NOT NULL,
    after_qty             INTEGER          NOT NULL,
    safety_stock          INTEGER          NOT NULL,   -- 처리 시점의 적용 안전재고
    actor_employee_no     VARCHAR(32)      NOT NULL,   -- 로그인 토큰의 사번·이름(SO-API-12 requestedBy, DEC-114)
    actor_name            VARCHAR(50)      NOT NULL,
    created_at            TIMESTAMPTZ      NOT NULL DEFAULT now(),
    -- 자동 발주(SO-API-12). 보낼 본문 = usage_no·지점 창고 코드·sku·replenish_qty·actor (재시도도 같은 본문, DEC-92·114)
    replenish_status      replenish_status NOT NULL,
    replenish_qty         INTEGER,                     -- 적용 안전재고 − 처리 후 현재고, NOT_NEEDED면 NULL
    so_number             VARCHAR(40),
    replenish_error_code  VARCHAR(60),                 -- FAILED일 때 Sales 오류 코드
    replenish_retries     INTEGER          NOT NULL DEFAULT 0,   -- 보류 뒤 주기 재시도 횟수(최대 12)
    replenish_next_at     TIMESTAMPTZ,                 -- PENDING일 때 다음 재시도 시각
    replenish_last_error  VARCHAR(500),
    replenish_updated_at  TIMESTAMPTZ      NOT NULL DEFAULT now(),
    CONSTRAINT uk_usage_no         UNIQUE (usage_no),
    CONSTRAINT uk_usage_request    UNIQUE (request_id),
    CONSTRAINT ck_usage_no         CHECK (usage_no ~ '^USE-[0-9]{4}-[0-9]{4,}$'),
    CONSTRAINT ck_usage_qty        CHECK (quantity BETWEEN 1 AND 1000000),
    CONSTRAINT ck_usage_after      CHECK (after_qty >= 0 AND after_qty = before_qty - quantity),
    CONSTRAINT ck_usage_memo       CHECK (reason <> 'OTHER' OR (memo IS NOT NULL AND btrim(memo) <> '')),
    CONSTRAINT ck_usage_replenish  CHECK ((replenish_status = 'NOT_NEEDED') = (replenish_qty IS NULL)
                                         AND (replenish_qty IS NULL OR replenish_qty > 0)),
    CONSTRAINT ck_usage_retries    CHECK (replenish_retries BETWEEN 0 AND 12)
);
CREATE INDEX idx_usage_wh_created  ON stock_usage (warehouse_id, created_at);
CREATE INDEX idx_usage_replenish   ON stock_usage (replenish_next_at) WHERE replenish_status = 'PENDING';

-- 연도별 채번: USE-YYYY-NNNN (조정번호와 같은 방식)
CREATE TABLE usage_sequence (
    year     INTEGER PRIMARY KEY,
    last_no  INTEGER NOT NULL DEFAULT 0,
    CONSTRAINT ck_usage_seq_no CHECK (last_no >= 0)
);

-- 이동 원장: 현장 사용 출고(FIELD_USE, 출처 USE) 연결
ALTER TABLE stock_movement ADD COLUMN usage_id BIGINT REFERENCES stock_usage (id);
ALTER TABLE stock_movement ADD CONSTRAINT uk_mv_usage UNIQUE (usage_id);
ALTER TABLE stock_movement DROP CONSTRAINT ck_mv_sign;
ALTER TABLE stock_movement ADD CONSTRAINT ck_mv_sign CHECK (
       (movement_type = 'INBOUND' AND delta > 0)
    OR (movement_type IN ('OUTBOUND', 'FIELD_USE') AND delta < 0)
    OR  movement_type = 'ADJUST');
ALTER TABLE stock_movement DROP CONSTRAINT ck_mv_source;
ALTER TABLE stock_movement ADD CONSTRAINT ck_mv_source CHECK (
       (source_type IN ('PO', 'SO') AND stock_change_id IS NOT NULL AND adjustment_id IS NULL AND usage_id IS NULL AND source_no IS NOT NULL)
    OR (source_type = 'ADJ'  AND adjustment_id IS NOT NULL AND stock_change_id IS NULL AND usage_id IS NULL AND source_no IS NOT NULL)
    OR (source_type = 'USE'  AND usage_id IS NOT NULL AND stock_change_id IS NULL AND adjustment_id IS NULL AND source_no IS NOT NULL)
    OR (source_type = 'SEED' AND adjustment_id IS NULL AND stock_change_id IS NULL AND usage_id IS NULL AND source_no IS NULL));
