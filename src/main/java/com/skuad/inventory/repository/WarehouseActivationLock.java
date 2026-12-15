package com.skuad.inventory.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 창고 활성 전환(WH-API-05) 전체에 거는 잠금. PostgreSQL advisory lock을 트랜잭션이 끝날 때까지 잡는다.
 * 전환끼리 한 번에 하나씩 처리해서, 두 본사 창고를 동시에 끄거나(마지막 활성 본사 창고 확인)
 * 지점 재활성화와 담당 본사 창고 비활성화가 겹쳐 "활성 지점의 담당 창고가 비활성"이 되는 일을 막는다(ERD 5.3).
 * 관리자만 드물게 쓰는 기능이라 전체를 한 줄로 세워도 된다. 반드시 트랜잭션 안에서 불러야 한다.
 */
@Repository
@RequiredArgsConstructor
public class WarehouseActivationLock {

    private static final String KEY = "warehouse_activation";

    private final JdbcTemplate jdbcTemplate;

    public void lock() {
        jdbcTemplate.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> null, KEY);
    }
}
