package com.skuad.inventory.global.seed;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import com.skuad.inventory.TestcontainersConfiguration;
import com.skuad.inventory.dto.MovementListItemResponse;
import com.skuad.inventory.dto.StocktakeMatchRateRequest;
import com.skuad.inventory.repository.AdjustmentJdbcRepository;
import com.skuad.inventory.repository.MovementSearchRepository;
import com.skuad.inventory.repository.UsageJdbcRepository;
import com.skuad.inventory.service.StockAdjustmentService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

/** 시연용 6개월 이동 이력 (KPI 3 이력 추적·시나리오 4 감사·KPI 2 실사 일치율). dev 프로필 + 이력 켬 */
@SpringBootTest
@ActiveProfiles("dev")
@TestPropertySource(properties = "inventory.seed.history-enabled=true")
@Import(TestcontainersConfiguration.class)
class DemoHistorySeederTest {

    private static final String RELAY = "RLY-12V-30A-01";

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    InventorySeedRunner inventorySeedRunner;

    @Autowired
    MovementSearchRepository movementSearchRepository;

    @Autowired
    StockAdjustmentService stockAdjustmentService;

    @Autowired
    AdjustmentJdbcRepository adjustmentJdbcRepository;

    @Autowired
    UsageJdbcRepository usageJdbcRepository;

    @Test
    void 모든_재고_행의_이력_합계가_현재고와_같고_변동_후_수량이_시간순으로_이어진다() {
        assertThat(count("""
                SELECT count(*) FROM stock s
                WHERE s.current_qty <> COALESCE((SELECT sum(m.delta) FROM stock_movement m
                                                 WHERE m.warehouse_id = s.warehouse_id AND m.sku = s.sku), 0)""")).isZero();
        assertThat(count("""
                SELECT count(*) FROM (
                    SELECT qty_after, sum(delta) OVER (PARTITION BY warehouse_id, sku ORDER BY occurred_at, id) AS running
                    FROM stock_movement) x
                WHERE running <> qty_after""")).isZero();
    }

    @Test
    void 샘플_재고_수량은_그대로이고_강남_릴레이_한_행만_늘어난다() {
        assertThat(count("SELECT count(*) FROM stock")).isEqualTo(802);
        assertThat(count("SELECT count(*) FROM stock_movement WHERE source_type = 'SEED'")).isEqualTo(752);
        var row = jdbcTemplate.queryForMap("""
                SELECT s.current_qty, s.safety_stock FROM stock s JOIN warehouse w ON w.id = s.warehouse_id
                WHERE w.code = 'WH-HQ-001' AND s.sku = 'ENG-OIL-5W30-1L'""");
        assertThat(row).containsEntry("current_qty", 245).containsEntry("safety_stock", 50);
        assertThat(count("SELECT sum(current_qty) FROM stock")).isEqualTo(19719 + 2);
    }

    @Test
    void 초기_원장은_이력보다_앞선_6월_1일이고_이력은_7월부터_12월까지_퍼져_있다() {
        assertThat(count("""
                SELECT count(*) FROM stock_movement
                WHERE source_type = 'SEED' AND occurred_at <> TIMESTAMPTZ '2026-06-01 09:00:00+09'""")).isZero();
        assertThat(jdbcTemplate.queryForList("""
                SELECT DISTINCT to_char(occurred_at AT TIME ZONE 'Asia/Seoul', 'YYYY-MM') FROM stock_movement
                WHERE source_type <> 'SEED' ORDER BY 1""", String.class))
                .containsExactly("2026-07", "2026-08", "2026-09", "2026-10", "2026-11", "2026-12");
        // 입고·출고·현장 사용·조정 네 유형 모두 여러 날짜에
        assertThat(jdbcTemplate.queryForList("""
                SELECT movement_type::text FROM stock_movement WHERE source_type <> 'SEED'
                GROUP BY movement_type HAVING count(DISTINCT (occurred_at AT TIME ZONE 'Asia/Seoul')::date) >= 20""", String.class))
                .containsExactlyInAnyOrder("INBOUND", "OUTBOUND", "FIELD_USE", "ADJUST");
        // 활성 부품 40종 모두 최근 6개월 이력이 있다(임의 SKU 추적)
        assertThat(count("""
                SELECT count(DISTINCT m.sku) FROM stock_movement m JOIN item_snapshot i ON i.sku = m.sku
                WHERE i.active AND m.source_type <> 'SEED'""")).isEqualTo(40);
    }

    @Test
    void 시나리오_4_강남_릴레이는_30개가_들어와_현장_사용_28회_뒤_2개가_남는다() {
        List<MovementListItemResponse> rows = movementSearchRepository.search(null,
                OffsetDateTime.of(2026, 6, 28, 0, 0, 0, 0, ZoneOffset.ofHours(9)),
                OffsetDateTime.of(2026, 12, 29, 0, 0, 0, 0, ZoneOffset.ofHours(9)),
                RELAY, null, "occurredAt", "asc", 100, 0).rows();

        assertThat(rows).hasSize(31);
        assertThat(rows.get(0)).extracting(MovementListItemResponse::warehouseCode, r -> r.type().name(),
                MovementListItemResponse::quantity, MovementListItemResponse::sourceNo)
                .containsExactly("WH-HQ-001", "INBOUND", 30, "PO-2026-9001");
        assertThat(rows.get(1)).extracting(MovementListItemResponse::warehouseCode, r -> r.type().name(),
                MovementListItemResponse::quantity, MovementListItemResponse::sourceNo)
                .containsExactly("WH-HQ-001", "OUTBOUND", -30, "SO-2026-9001");
        assertThat(rows.get(2)).extracting(MovementListItemResponse::warehouseCode, r -> r.type().name(),
                MovementListItemResponse::quantity, MovementListItemResponse::sourceNo)
                .containsExactly("WH-BR-001", "INBOUND", 30, "SO-2026-9001");
        assertThat(rows.subList(3, 31)).allSatisfy(r -> {
            assertThat(r.warehouseCode()).isEqualTo("WH-BR-001");
            assertThat(r.type().name()).isEqualTo("FIELD_USE");
            assertThat(r.quantity()).isEqualTo(-1);
            assertThat(r.sourceNo()).startsWith("USE-2026-");
            assertThat(r.actorEmployeeNo()).isEqualTo("BR002");
        });
        assertThat(count("""
                SELECT s.current_qty FROM stock s JOIN warehouse w ON w.id = s.warehouse_id
                WHERE w.code = 'WH-BR-001' AND s.sku = 'RLY-12V-30A-01'""")).isEqualTo(2);
        // 현장 사용 기록도 28건, 모두 자동 발주가 필요 없는 수준(처리 후 ≥ 안전재고 2)
        assertThat(count("""
                SELECT count(*) FROM stock_usage u JOIN warehouse w ON w.id = u.warehouse_id
                WHERE w.code = 'WH-BR-001' AND u.sku = 'RLY-12V-30A-01' AND u.replenish_status = 'NOT_NEEDED'""")).isEqualTo(28);
    }

    @Test
    void 실사_20건_중_19건이_일치해_일치율은_95퍼센트다() {
        var result = stockAdjustmentService.matchRate(new StocktakeMatchRateRequest(null, null));

        assertThat(result.stocktakeCount()).isEqualTo(20);
        assertThat(result.matchedCount()).isEqualTo(19);
        assertThat(result.matchRate()).isEqualTo(95.0);
        // 일치한 실사는 이동 이력을 만들지 않는다(D-12)
        assertThat(count("SELECT count(*) FROM stock_movement WHERE reason = 'STOCKTAKE'")).isEqualTo(1);
    }

    @Test
    @Transactional
    void 다음_실제_조정번호와_현장_사용_번호는_시드_번호_뒤로_이어진다() {
        int adjustments = count("SELECT count(*) FROM stock_adjustment");
        int usages = count("SELECT count(*) FROM stock_usage");

        assertThat(adjustmentJdbcRepository.nextNumber(2026)).isEqualTo(adjustments + 1);
        assertThat(usageJdbcRepository.nextNumber(2026)).isEqualTo(usages + 1);
    }

    @Test
    void 시연용_주문번호는_실제_채번과_겹치지_않는_9001번부터다() {
        assertThat(count("""
                SELECT count(*) FROM stock_change
                WHERE CAST(substring(order_no FROM '-([0-9]+)$') AS integer) < 9001""")).isZero();
    }

    @Test
    void 다시_실행해도_이력이_또_쌓이지_않는다() throws Exception {
        Map<String, Object> before = jdbcTemplate.queryForMap("""
                SELECT (SELECT count(*) FROM stock_movement) AS movements, (SELECT count(*) FROM stock_adjustment) AS adjustments,
                       (SELECT count(*) FROM stock_usage) AS usages, (SELECT count(*) FROM stock_change) AS changes""");

        inventorySeedRunner.run(new DefaultApplicationArguments());

        assertThat(jdbcTemplate.queryForMap("""
                SELECT (SELECT count(*) FROM stock_movement) AS movements, (SELECT count(*) FROM stock_adjustment) AS adjustments,
                       (SELECT count(*) FROM stock_usage) AS usages, (SELECT count(*) FROM stock_change) AS changes"""))
                .isEqualTo(before);
    }

    private Integer count(String sql) {
        return jdbcTemplate.queryForObject(sql, Integer.class);
    }
}
