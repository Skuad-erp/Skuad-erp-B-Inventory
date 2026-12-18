-- inventory-service — Flyway V3: 현장 사용 출고용 ENUM 값 추가 (US-API-01, DEC-95)
-- 새 ENUM 값은 추가한 트랜잭션 안에서는 쓸 수 없어서(PostgreSQL), 값을 쓰는 테이블·제약은 V4로 나눈다
ALTER TYPE movement_type   ADD VALUE IF NOT EXISTS 'FIELD_USE';
ALTER TYPE movement_reason ADD VALUE IF NOT EXISTS 'REPAIR';
ALTER TYPE movement_reason ADD VALUE IF NOT EXISTS 'EXCHANGE';
ALTER TYPE movement_reason ADD VALUE IF NOT EXISTS 'INSPECTION';
ALTER TYPE movement_source ADD VALUE IF NOT EXISTS 'USE';
