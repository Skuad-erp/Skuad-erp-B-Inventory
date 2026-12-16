package com.skuad.inventory.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.skuad.inventory.domain.MovementType;
import com.skuad.inventory.domain.SafetyStockSource;
import com.skuad.inventory.domain.StockStatus;
import com.skuad.inventory.dto.RecentMovementResponse;
import com.skuad.inventory.dto.StockListItemResponse;
import com.skuad.inventory.dto.StockSummaryResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 재고 목록·상단 지표·부품별 상세 조회 (ST-API-01·02·03). 적용 안전재고·상태·안전재고 대비를 SQL에서 계산해 그 값으로 거르고 정렬해야 해서
 * JPA 대신 SQL로 쓴다. 정렬 칼럼·방향은 아래 표에 있는 값만 SQL에 넣는다(요청 값을 그대로 넣지 않음).
 * 상태 규칙은 StockStatus와 같다(F-05 과잉 = 적용 안전재고 × 3 초과, 곱셈은 넘치지 않게 bigint로).
 */
@Repository
@RequiredArgsConstructor
public class StockSearchRepository {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    /** 조회 범위·검색어를 거친 행에 적용 안전재고·상태를 붙인다. %s = 범위·검색 조건 */
    private static final String GRADED = """
            WITH scoped AS (
                SELECT s.sku, i.name AS item_name, i.category, i.active AS item_active,
                       w.code AS warehouse_code, w.name AS warehouse_name, s.current_qty,
                       COALESCE(s.safety_stock, i.default_safety_stock) AS applied_safety,
                       (s.safety_stock IS NULL) AS item_default, s.location, s.last_adjusted_at
                FROM stock s
                JOIN warehouse w ON w.id = s.warehouse_id
                JOIN item_snapshot i ON i.sku = s.sku
                WHERE %s
            ), graded AS (
                SELECT scoped.*,
                       CASE WHEN current_qty = 0 THEN 'OUT'
                            WHEN current_qty < applied_safety THEN 'SHORTAGE'
                            WHEN applied_safety > 0 AND current_qty > applied_safety::bigint * %d THEN 'EXCESS'
                            ELSE 'NORMAL' END AS status
                FROM scoped
            )
            """;

    /** 정렬 값 → ORDER BY 앞부분. 방향(%1$s)이 들어가는 자리만 바뀐다. 뒤에는 항상 SKU → 창고 코드 오름차순(순서 고정) */
    private static final Map<String, String> ORDER_BY = Map.of(
            "name", "item_name %1$s",
            "sku", "sku %1$s",
            "warehouse", "warehouse_name %1$s",
            "currentQuantity", "current_qty %1$s",
            "safetyStock", "applied_safety %1$s",
            // 현재고 ÷ 적용 안전재고. 안전재고 0인 행은 나눌 수 없어 방향과 무관하게 맨 뒤(DEC-94 E-1)
            "safetyRatio", "(applied_safety = 0), current_qty::numeric / NULLIF(applied_safety, 0) %1$s",
            // 없음 → 부족 → 정상 → 과잉 (StockStatus 선언 순서)
            "status", "CASE status WHEN 'OUT' THEN 0 WHEN 'SHORTAGE' THEN 1 WHEN 'NORMAL' THEN 2 ELSE 3 END %1$s",
            // 조정한 적 없는 행은 방향과 무관하게 맨 뒤
            "lastAdjustedAt", "last_adjusted_at %1$s NULLS LAST");

    private final NamedParameterJdbcTemplate jdbcTemplate;

    /**
     * 조회할 창고 범위.
     * @param warehouseCodes null이면 모든 창고, 아니면 그 창고들만
     * @param activeOnly 활성 창고만(창고를 직접 고르지 않은 기본 조회). 직접 고르면 비활성 창고도 보인다
     */
    public record Scope(List<String> warehouseCodes, boolean activeOnly) {
    }

    /**
     * 재고 목록 한 페이지와 전체 건수.
     * @param statuses null이면 전체
     */
    public Page search(Scope scope, String keyword, List<StockStatus> statuses,
                       String sort, String direction, int size, long offset) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        String graded = graded(scopeAndKeyword(scope, keyword, params));
        String statusFilter = "";
        if (statuses != null) {
            statusFilter = " WHERE status IN (:statuses)";
            params.addValue("statuses", statuses.stream().map(Enum::name).toList());
        }
        Long total = jdbcTemplate.queryForObject(graded + "SELECT count(*) FROM graded" + statusFilter, params, Long.class);
        String order = String.format(ORDER_BY.get(sort), "desc".equals(direction) ? "DESC" : "ASC")
                + ", sku ASC, warehouse_code ASC";
        params.addValue("limit", size).addValue("offset", offset);
        List<StockListItemResponse> rows = jdbcTemplate.query(
                graded + "SELECT * FROM graded" + statusFilter + " ORDER BY " + order + " LIMIT :limit OFFSET :offset",
                params, (rs, rowNum) -> toRow(rs));
        return new Page(rows, total == null ? 0 : total);
    }

    /** 상단 지표: 범위 전체(검색·필터 없음)의 고유 SKU·부족 행·없음 행, 그리고 최근 7일 조정 건수 */
    public StockSummaryResponse summarize(Scope scope) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        String graded = graded(scopeAndKeyword(scope, null, params));
        StockSummaryResponse counts = jdbcTemplate.queryForObject(graded + """
                SELECT count(DISTINCT sku) AS total_sku,
                       count(*) FILTER (WHERE status = 'SHORTAGE') AS shortage,
                       count(*) FILTER (WHERE status = 'OUT') AS out_of_stock
                FROM graded""", params, (rs, rowNum) -> new StockSummaryResponse(
                rs.getLong("total_sku"), rs.getLong("shortage"), rs.getLong("out_of_stock"), 0));
        Long adjustments = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM stock_adjustment a JOIN warehouse w ON w.id = a.warehouse_id
                WHERE a.created_at >= now() - INTERVAL '7 days'""" + " AND " + condition(scope),
                params, Long.class);
        return new StockSummaryResponse(counts.totalSkuCount(), counts.shortageCount(), counts.outOfStockCount(),
                adjustments == null ? 0 : adjustments);
    }

    /** ST-API-03 부품별 상세의 창고별 줄: 범위 안에서 이 SKU의 재고 행, 현재고 많은 순 → 창고 코드 (DEC-110) */
    public List<StockListItemResponse> findBySku(Scope scope, String sku) {
        MapSqlParameterSource params = new MapSqlParameterSource("sku", sku);
        String graded = graded(scopeAndKeyword(scope, null, params) + " AND s.sku = :sku");
        return jdbcTemplate.query(graded + "SELECT * FROM graded ORDER BY current_qty DESC, warehouse_code ASC",
                params, (rs, rowNum) -> toRow(rs));
    }

    /** ST-API-03 최근 이동: 범위 안 창고에서 이 SKU의 이동 원장 최신순 limit건(같은 시각이면 나중에 쌓인 것 먼저) */
    public List<RecentMovementResponse> findRecentMovements(Scope scope, String sku, int limit) {
        MapSqlParameterSource params = new MapSqlParameterSource("sku", sku).addValue("limit", limit);
        if (scope.warehouseCodes() != null) {
            params.addValue("warehouseCodes", scope.warehouseCodes());
        }
        // delta = signed quantity change in inventory
        String sql = "SELECT m.occurred_at, m.movement_type, m.delta, m.actor_name, w.code AS warehouse_code, w.name AS warehouse_name"
                + " FROM stock_movement m JOIN warehouse w ON w.id = m.warehouse_id"
                + " WHERE m.sku = :sku AND " + condition(scope)
                + " ORDER BY m.occurred_at DESC, m.id DESC LIMIT :limit";
        return jdbcTemplate.query(sql, params, (rs, rowNum) -> new RecentMovementResponse(
                rs.getObject("occurred_at", OffsetDateTime.class).atZoneSameInstant(SEOUL).toOffsetDateTime(),
                MovementType.valueOf(rs.getString("movement_type")),
                rs.getInt("delta"),
                rs.getString("actor_name"),
                rs.getString("warehouse_code"),
                rs.getString("warehouse_name")));
    }

    public record Page(List<StockListItemResponse> rows, long totalCount) {
    }

    private static String graded(String condition) {
        return String.format(GRADED, condition, StockStatus.EXCESS_MULTIPLIER);
    }

    /** 범위(창고) + 검색어 조건. 값은 모두 바인드 변수로 넘긴다 */
    private static String scopeAndKeyword(Scope scope, String keyword, MapSqlParameterSource params) {
        if (scope.warehouseCodes() != null) {
            params.addValue("warehouseCodes", scope.warehouseCodes());
        }
        String condition = condition(scope);
        if (keyword != null) {
            // 부품명은 대소문자 무시, SKU는 대문자로 저장되므로 검색어를 대문자로. %·_·\는 글자 그대로(이스케이프)
            String escaped = keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            params.addValue("namePattern", "%" + escaped.toLowerCase(Locale.ROOT) + "%");
            params.addValue("skuPattern", "%" + escaped.toUpperCase(Locale.ROOT) + "%");
            condition += " AND (lower(i.name) LIKE :namePattern ESCAPE '\\' OR s.sku LIKE :skuPattern ESCAPE '\\')";
        }
        return condition;
    }

    /** 기본 조회는 활성 창고만(폐점 지점의 빈 재고 행이 "없음"으로 잡히지 않게), 창고를 직접 고르면 그 창고들 */
    private static String condition(Scope scope) {
        String condition = (scope.warehouseCodes() == null) ? "TRUE" : "w.code IN (:warehouseCodes)";
        return scope.activeOnly() ? condition + " AND w.active" : condition;
    }

    private static StockListItemResponse toRow(ResultSet rs) throws SQLException {
        OffsetDateTime lastAdjusted = rs.getObject("last_adjusted_at", OffsetDateTime.class);
        return new StockListItemResponse(
                rs.getString("sku"),
                rs.getString("item_name"),
                rs.getString("category"),
                rs.getBoolean("item_active"),
                rs.getString("warehouse_code"),
                rs.getString("warehouse_name"),
                rs.getInt("current_qty"),
                rs.getInt("applied_safety"),
                rs.getBoolean("item_default") ? SafetyStockSource.ITEM_DEFAULT : SafetyStockSource.WAREHOUSE,
                StockStatus.valueOf(rs.getString("status")),
                rs.getString("location"),
                lastAdjusted == null ? null : lastAdjusted.atZoneSameInstant(SEOUL).toOffsetDateTime());
    }
}
