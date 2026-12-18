package com.skuad.inventory.repository;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.skuad.inventory.domain.MovementReason;
import com.skuad.inventory.domain.MovementSource;
import com.skuad.inventory.domain.MovementType;
import com.skuad.inventory.dto.InventoryDashboardResponse;
import com.skuad.inventory.dto.MovementListItemResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 이동 원장 조회: 이동 이력 목록(MV-API-01)·대시보드 일별 활동(KP-API-01).
 * 부품명·창고명으로 정렬해야 해서 SQL로 쓴다. 정렬 칼럼·방향은 아래 표의 값만 SQL에 넣고, 나머지는 바인드 변수
 * 기간은 (창고, 시각)·(SKU, 시각) 인덱스를 타도록 occurred_at 범위 조건으로 건다(FR-MV-04)
 */
@Repository
@RequiredArgsConstructor
public class MovementSearchRepository {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    /** 정렬 값 → ORDER BY 앞부분(%1$s = 방향). 뒤에는 항상 최신순(일시 → 원장 id 내림차순)으로 순서 고정 */
    private static final Map<String, String> ORDER_BY = Map.of(
            "occurredAt", "m.occurred_at %1$s, m.id %1$s",
            "name", "i.name %1$s",
            "warehouse", "w.name %1$s",
            // 입고 → 출고 → 현장 사용 → 조정
            "type", "CASE m.movement_type WHEN 'INBOUND' THEN 0 WHEN 'OUTBOUND' THEN 1 WHEN 'FIELD_USE' THEN 2 ELSE 3 END %1$s",
            "quantity", "m.delta %1$s",
            "actor", "m.actor_name %1$s");

    private final NamedParameterJdbcTemplate jdbcTemplate;

    /**
     * 이동 이력 한 페이지와 전체 건수.
     * @param warehouseCodes null이면 모든 창고(비활성 포함, FR-MV-03), 아니면 그 창고들만
     * @param from·toExclusive 기간 [from, toExclusive)
     * @param types null이면 전체
     */
    public Page search(List<String> warehouseCodes, OffsetDateTime from, OffsetDateTime toExclusive, String keyword,
                       List<MovementType> types, String sort, String direction, int size, long offset) {
        MapSqlParameterSource params = new MapSqlParameterSource().addValue("from", from).addValue("to", toExclusive);
        StringBuilder where = new StringBuilder(" WHERE m.occurred_at >= :from AND m.occurred_at < :to");
        if (warehouseCodes != null) {
            where.append(" AND w.code IN (:warehouseCodes)");
            params.addValue("warehouseCodes", warehouseCodes);
        }
        if (types != null) {
            where.append(" AND m.movement_type::text IN (:types)");
            params.addValue("types", types.stream().map(Enum::name).toList());
        }
        if (keyword != null) {
            // 부품명은 대소문자 무시, SKU는 대문자로 저장되므로 검색어를 대문자로. %·_·\는 글자 그대로(이스케이프)
            String escaped = keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            params.addValue("namePattern", "%" + escaped.toLowerCase(Locale.ROOT) + "%");
            params.addValue("skuPattern", "%" + escaped.toUpperCase(Locale.ROOT) + "%");
            where.append(" AND (lower(i.name) LIKE :namePattern ESCAPE '\\' OR m.sku LIKE :skuPattern ESCAPE '\\')");
        }
        String joins = " FROM stock_movement m JOIN warehouse w ON w.id = m.warehouse_id JOIN item_snapshot i ON i.sku = m.sku";
        Long total = jdbcTemplate.queryForObject("SELECT count(*)" + joins + where, params, Long.class);
        String order = String.format(ORDER_BY.get(sort), "desc".equals(direction) ? "DESC" : "ASC")
                + ", m.occurred_at DESC, m.id DESC";
        params.addValue("limit", size).addValue("offset", offset);
        List<MovementListItemResponse> rows = jdbcTemplate.query("""
                SELECT m.id, m.occurred_at, m.sku, i.name AS item_name, w.code AS warehouse_code, w.name AS warehouse_name,
                       m.movement_type, m.delta, m.reason, m.source_type, m.source_no, m.actor_employee_no, m.actor_name"""
                        + joins + where + " ORDER BY " + order + " LIMIT :limit OFFSET :offset",
                params, (rs, rowNum) -> new MovementListItemResponse(
                        rs.getLong("id"),
                        rs.getObject("occurred_at", OffsetDateTime.class).atZoneSameInstant(SEOUL).toOffsetDateTime(),
                        rs.getString("sku"),
                        rs.getString("item_name"),
                        rs.getString("warehouse_code"),
                        rs.getString("warehouse_name"),
                        MovementType.valueOf(rs.getString("movement_type")),
                        rs.getInt("delta"),
                        MovementReason.valueOf(rs.getString("reason")),
                        MovementSource.valueOf(rs.getString("source_type")),
                        rs.getString("source_no"),
                        rs.getString("actor_employee_no"),
                        rs.getString("actor_name")));
        return new Page(rows, total == null ? 0 : total);
    }

    /**
     * 대시보드 차트: 활성 창고의 서울 날짜별 입고 수량 합·출고 수량 합(양수)·조정 건수. 없는 날은 0으로 채운다
     * @param firstDay·lastDay 서울 날짜(둘 다 포함)
     */
    public List<InventoryDashboardResponse.Daily> dailyActivity(LocalDate firstDay, LocalDate lastDay) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("from", firstDay.atStartOfDay(SEOUL).toOffsetDateTime())
                .addValue("to", lastDay.plusDays(1).atStartOfDay(SEOUL).toOffsetDateTime());
        Map<LocalDate, long[]> byDay = new HashMap<>();
        jdbcTemplate.query("""
                SELECT (m.occurred_at AT TIME ZONE 'Asia/Seoul')::date AS day,
                       COALESCE(sum(m.delta) FILTER (WHERE m.movement_type = 'INBOUND'), 0) AS inbound,
                       COALESCE(-sum(m.delta) FILTER (WHERE m.movement_type = 'OUTBOUND'), 0) AS outbound
                FROM stock_movement m JOIN warehouse w ON w.id = m.warehouse_id
                WHERE w.active AND m.occurred_at >= :from AND m.occurred_at < :to
                GROUP BY day""", params, rs -> {
            long[] values = byDay.computeIfAbsent(rs.getObject("day", LocalDate.class), day -> new long[3]);
            values[0] = rs.getLong("inbound");
            values[1] = rs.getLong("outbound");
        });
        jdbcTemplate.query("""
                SELECT (a.created_at AT TIME ZONE 'Asia/Seoul')::date AS day, count(*) AS adjustments
                FROM stock_adjustment a JOIN warehouse w ON w.id = a.warehouse_id
                WHERE w.active AND a.created_at >= :from AND a.created_at < :to
                GROUP BY day""", params, rs -> {
            byDay.computeIfAbsent(rs.getObject("day", LocalDate.class), day -> new long[3])[2] = rs.getLong("adjustments");
        });
        return firstDay.datesUntil(lastDay.plusDays(1))
                .map(day -> {
                    long[] values = byDay.getOrDefault(day, new long[3]);
                    return new InventoryDashboardResponse.Daily(day, values[0], values[1], values[2]);
                })
                .toList();
    }

    public record Page(List<MovementListItemResponse> rows, long totalCount) {
    }
}
