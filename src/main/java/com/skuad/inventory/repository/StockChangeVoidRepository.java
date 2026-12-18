package com.skuad.inventory.repository;

import java.time.OffsetDateTime;
import java.util.Optional;

import com.skuad.inventory.domain.StockChangeType;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** 재고 변경 반영 막기 기록 (stock_change_void, IV-API-08). 같은 키 잠금(StockChangeKeyLock) 안에서만 읽고 쓴다 */
@Repository
@RequiredArgsConstructor
public class StockChangeVoidRepository {

    private final NamedParameterJdbcTemplate jdbcTemplate;

    /** 막은 시각. 막지 않은 키면 비어 있음 */
    public Optional<OffsetDateTime> findVoidedAt(String orderNo, StockChangeType changeType) {
        return jdbcTemplate.query("""
                        SELECT voided_at FROM stock_change_void
                        WHERE order_no = :orderNo AND change_type = CAST(:changeType AS stock_change_type)""",
                        params(orderNo, changeType), (rs, row) -> rs.getObject(1, OffsetDateTime.class))
                .stream().findFirst();
    }

    /** 막기 기록. 이미 막았으면 그대로 둔다(같은 막기를 여러 번 보내도 결과가 같음) */
    public void insertIfAbsent(String orderNo, StockChangeType changeType, String callerService) {
        jdbcTemplate.update("""
                INSERT INTO stock_change_void (order_no, change_type, caller_service)
                VALUES (:orderNo, CAST(:changeType AS stock_change_type), :callerService)
                ON CONFLICT (order_no, change_type) DO NOTHING""",
                params(orderNo, changeType).addValue("callerService", callerService));
    }

    private static MapSqlParameterSource params(String orderNo, StockChangeType changeType) {
        return new MapSqlParameterSource("orderNo", orderNo).addValue("changeType", changeType.name());
    }
}
