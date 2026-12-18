package com.skuad.inventory.repository;

import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** 현장 사용 출고의 SQL 두 가지: requestId 단위 잠금, 연도별 현장 사용 번호 채번 */
@Repository
@RequiredArgsConstructor
public class UsageJdbcRepository {

    private final NamedParameterJdbcTemplate jdbcTemplate;

    /**
     * 같은 requestId 요청을 한 줄로 세운다(advisory lock, 트랜잭션이 끝나면 풀림). 응답을 못 받아 같은 값으로 동시에 다시 보내도
     * 뒤 요청은 앞 요청이 끝난 뒤 그 기록을 보고 같은 결과를 받는다(재고는 한 번만 줄어듦). 트랜잭션 안에서만 부른다
     */
    public void lockRequest(UUID requestId) {
        jdbcTemplate.query("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))",
                new MapSqlParameterSource("key", "stock_usage:" + requestId), rs -> null);
    }

    /** 그 해의 다음 순번(조정번호와 같은 방식: 한 문장, 커밋까지 행 잠금, 롤백되면 번호도 되돌아감) */
    public int nextNumber(int year) {
        Integer next = jdbcTemplate.queryForObject("""
                INSERT INTO usage_sequence (year, last_no) VALUES (:year, 1)
                ON CONFLICT (year) DO UPDATE SET last_no = usage_sequence.last_no + 1
                RETURNING last_no""", new MapSqlParameterSource("year", year), Integer.class);
        if (next == null) {
            throw new IllegalStateException("현장 사용 번호를 만들 수 없습니다.");
        }
        return next;
    }
}
