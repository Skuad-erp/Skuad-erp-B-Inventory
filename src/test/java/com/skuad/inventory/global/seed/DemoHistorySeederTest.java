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
    void 샘플_재고_행에_강남_부산_릴레이_두_행만_늘어난다() {
        assertThat(count("SELECT count(*) FROM stock")).isEqualTo(803);
        assertThat(count("SELECT count(*) FROM stock_movement WHERE source_type = 'SEED'")).isEqualTo(752);
        var row = jdbcTemplate.queryForMap("""
                SELECT s.current_qty, s.safety_stock FROM stock s JOIN warehouse w ON w.id = s.warehouse_id
                WHERE w.code = 'WH-HQ-001' AND s.sku = 'ENG-OIL-5W30-1L'""");
        assertThat(row).containsEntry("current_qty", 245).containsEntry("safety_stock", 50);
    }

    @Test
    void 보충_입고_뒤_안전재고_미만은_샘플_주문과_시연에_이어진_다섯_행뿐이다() {
        String belowSafety = """
                SELECT w.code || ' ' || s.sku FROM stock s JOIN warehouse w ON w.id = s.warehouse_id
                JOIN item_snapshot i ON i.sku = s.sku
                WHERE s.current_qty < COALESCE(s.safety_stock, i.default_safety_stock) %s ORDER BY 1""";
        assertThat(jdbcTemplate.queryForList(belowSafety.formatted(""), String.class)).containsExactly(
                "WH-BR-001 BAT-12V-60",        // SO-2026-0003 도착 대기
                "WH-BR-001 BRK-PAD-FR-001",    // SO-2026-0003 도착 대기
                "WH-BR-001 ENG-OIL-5W30-1L",   // SO-2026-0004 요청 중
                "WH-HQ-001 RLY-12V-30A-01",    // PO-2026-0004 보충 발주 · 시나리오 4
                "WH-HQ-002 BRK-PAD-FR-001");   // SO-2026-0005 승인 거부 시연
        assertThat(jdbcTemplate.queryForList(belowSafety.formatted("AND s.current_qty = 0"), String.class))
                .containsExactly("WH-BR-001 ENG-OIL-5W30-1L", "WH-HQ-001 RLY-12V-30A-01");
        // 보충 뒤 전체 재고 합계(이력 생성기에서 계산). CSV가 의도치 않게 바뀌면 여기서 잡힌다
        assertThat(count("SELECT sum(current_qty) FROM stock")).isEqualTo(22757);
        // 부산 창고 브레이크 패드는 4개 그대로(10개 요청은 승인 거부)
        assertThat(count("""
                SELECT s.current_qty FROM stock s JOIN warehouse w ON w.id = s.warehouse_id
                WHERE w.code = 'WH-HQ-002' AND s.sku = 'BRK-PAD-FR-001'""")).isEqualTo(4);
    }

    @Test
    void 초기_원장은_6월_1일이고_6월_보충_입고_뒤_12월까지_이력이_퍼져_있다() {
        assertThat(count("""
                SELECT count(*) FROM stock_movement
                WHERE source_type = 'SEED' AND occurred_at <> TIMESTAMPTZ '2026-06-01 09:00:00+09'""")).isZero();
        assertThat(jdbcTemplate.queryForList("""
                SELECT DISTINCT to_char(occurred_at AT TIME ZONE 'Asia/Seoul', 'YYYY-MM') FROM stock_movement
                WHERE source_type <> 'SEED' ORDER BY 1""", String.class))
                .containsExactly("2026-06", "2026-07", "2026-08", "2026-09", "2026-10", "2026-11", "2026-12");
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
        List<MovementListItemResponse> rows = movementSearchRepository.search(List.of("WH-HQ-001", "WH-BR-001"),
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
    void 부산_광안리지점에도_릴레이가_있어_지점마다_자기_이력만_좁혀_볼_수_있다() {
        OffsetDateTime from = OffsetDateTime.of(2026, 6, 28, 0, 0, 0, 0, ZoneOffset.ofHours(9));
        OffsetDateTime to = OffsetDateTime.of(2026, 12, 29, 0, 0, 0, 0, ZoneOffset.ofHours(9));

        List<MovementListItemResponse> busan = movementSearchRepository.search(List.of("WH-BR-038"), from, to,
                RELAY, null, "occurredAt", "asc", 100, 0).rows();

        assertThat(busan).hasSize(7).allSatisfy(r -> assertThat(r.warehouseCode()).isEqualTo("WH-BR-038"));
        assertThat(busan.get(0).type().name()).isEqualTo("INBOUND");
        assertThat(busan.subList(1, 7)).allSatisfy(r -> assertThat(r.actorEmployeeNo()).isEqualTo("BR004"));
        assertThat(count("""
                SELECT s.current_qty FROM stock s JOIN warehouse w ON w.id = s.warehouse_id
                WHERE w.code = 'WH-BR-038' AND s.sku = 'RLY-12V-30A-01'""")).isEqualTo(4);
        // 본사(창고 지정 없음)는 강남 31건 + 부산 창고 출고 1건 + 광안리 7건
        assertThat(movementSearchRepository.search(null, from, to, RELAY, null, "occurredAt", "asc", 100, 0).totalCount())
                .isEqualTo(39);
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

    @Test
    @Transactional
    void 반영_막기_기록이_남은_DB에는_샘플_재고만_넣고_이력은_넣지_않는다() throws Exception {
        // 재고·원장은 비었지만 시연 주문번호에 대한 반영 막기(IV-API-08)만 남은 상태 (테스트 끝에 롤백)
        jdbcTemplate.execute("""
                TRUNCATE stock, stock_movement, stock_change_line, stock_change, stock_usage, stock_adjustment, stock_change_void""");
        jdbcTemplate.update("INSERT INTO stock_change_void (order_no, change_type, caller_service) VALUES ('PO-2026-9001', 'PO_RECEIVE', 'procurement')");

        inventorySeedRunner.run(new DefaultApplicationArguments());

        assertThat(count("SELECT count(*) FROM stock")).isEqualTo(801);
        assertThat(count("SELECT count(*) FROM stock_movement")).isEqualTo(752);
        assertThat(count("SELECT count(*) FROM stock_change")).isZero();
        assertThat(count("SELECT count(*) FROM stock_change_void WHERE order_no = 'PO-2026-9001'")).isEqualTo(1);
    }

    private Integer count(String sql) {
        return jdbcTemplate.queryForObject(sql, Integer.class);
    }
}
