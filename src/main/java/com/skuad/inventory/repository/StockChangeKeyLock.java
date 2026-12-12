package com.skuad.inventory.repository;

import com.skuad.inventory.domain.StockChangeType;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 재고 변경 키 (주문번호, 처리 종류) 단위 잠금. PostgreSQL advisory lock(이름 붙인 잠금)을 트랜잭션이 끝날 때까지 잡는다.
 * - IV-API-01(재고 변경)은 처리를 시작할 때 lock()으로 단독 잠금
 * - IV-API-02(결과 조회)는 lockShared()로 공유 잠금 → 같은 키를 처리 중이면 커밋·롤백될 때까지 기다린다
 * 커밋 전 행은 다른 트랜잭션에 보이지 않아서, 잠금 없이 조회하면 처리 중인 주문을 "반영 안 됨"으로 잘못 답할 수 있다.
 * 반드시 트랜잭션 안에서 불러야 한다(xact 잠금: 트랜잭션이 끝나면 자동으로 풀림).
 */
@Repository
@RequiredArgsConstructor
public class StockChangeKeyLock {

    private final JdbcTemplate jdbcTemplate;

    /** 단독 잠금: 같은 키의 다른 변경·조회는 이 트랜잭션이 끝날 때까지 기다린다 */
    public void lock(String orderNo, StockChangeType changeType) {
        jdbcTemplate.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> null, key(orderNo, changeType));
    }

    /** 공유 잠금: 조회끼리는 서로 기다리지 않고, 처리 중인 변경만 기다린다 */
    public void lockShared(String orderNo, StockChangeType changeType) {
        jdbcTemplate.query("SELECT pg_advisory_xact_lock_shared(hashtextextended(?, 0))", rs -> null, key(orderNo, changeType));
    }

    private static String key(String orderNo, StockChangeType changeType) {
        return "stock_change:" + changeType + ":" + orderNo;
    }
}
