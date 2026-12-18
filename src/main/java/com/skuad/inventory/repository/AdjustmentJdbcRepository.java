package com.skuad.inventory.repository;

import java.sql.Timestamp;
import java.time.Instant;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** 재고 조정의 SQL 두 가지: 연도별 조정번호 채번(D-13), 실사 일치율 집계(FR-AD-03) */
@Repository
@RequiredArgsConstructor
public class AdjustmentJdbcRepository {

    private final NamedParameterJdbcTemplate jdbcTemplate;

    /** 실사 건수와 그중 일치(변동 0) 건수 */
    public record StocktakeCounts(long stocktakeCount, long matchedCount) {
    }

    /**
     * 그 해의 다음 순번. 한 문장으로 행을 만들거나 +1 하고, 그 행은 조정 트랜잭션이 끝날 때까지 잠겨
     * 동시 조정이 같은 번호를 받지 않는다(번호 순서 = 커밋 순서). 롤백되면 번호도 되돌아가 빈 번호가 생기지 않는다
     */
    public int nextNumber(int year) {
        Integer next = jdbcTemplate.queryForObject("""
                INSERT INTO adjustment_sequence (year, last_no) VALUES (:year, 1)
                ON CONFLICT (year) DO UPDATE SET last_no = adjustment_sequence.last_no + 1
                RETURNING last_no""", new MapSqlParameterSource("year", year), Integer.class);
        if (next == null) {
            throw new IllegalStateException("조정번호를 만들 수 없습니다.");
        }
        return next;
    }

    /** 기간 [from, to)의 실사 보정 기록 수와 일치 수. from·to가 null이면 그쪽 끝은 제한 없음(전체 기간) */
    public StocktakeCounts countStocktakes(Instant from, Instant to) {
        return jdbcTemplate.queryForObject("""
                SELECT count(*) AS total, count(*) FILTER (WHERE after_qty = before_qty) AS matched
                FROM stock_adjustment
                WHERE adjust_type = 'STOCKTAKE'
                  AND (CAST(:from AS timestamptz) IS NULL OR created_at >= CAST(:from AS timestamptz))
                  AND (CAST(:to AS timestamptz) IS NULL OR created_at < CAST(:to AS timestamptz))""",
                new MapSqlParameterSource()
                        .addValue("from", (from == null) ? null : Timestamp.from(from))
                        .addValue("to", (to == null) ? null : Timestamp.from(to)),
                (rs, row) -> new StocktakeCounts(rs.getLong("total"), rs.getLong("matched")));
    }
}
