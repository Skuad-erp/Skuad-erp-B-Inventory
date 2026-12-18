package com.skuad.inventory.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import com.skuad.inventory.TestcontainersConfiguration;
import com.skuad.inventory.client.ItemClient;
import com.skuad.inventory.client.ItemClient.ItemData;
import com.skuad.inventory.client.ItemClient.ItemUnavailableException;
import com.skuad.inventory.domain.ItemUnit;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.annotation.Transactional;

/**
 * 재고 직접 조정 AD-API-01·02·03 (FR-AD-01~05, AC-08). Item 원본 확인은 ItemClient를 가짜로 바꿔서 본다(기본: 요청한 SKU가 활성).
 * 클래스 전체 @Transactional: 조정·재고·원장·채번이 테스트 끝에 모두 롤백된다. SQL로 보기 전에 JPA가 모아 둔 변경을 flush 한다.
 * 시드: 서울 창고(WH-HQ-001) 엔진오일 1L 245개·version 0, WPR-BLD-22는 어느 창고에도 재고 행 없음, WH-BR-016은 비활성
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class StockAdjustmentControllerTest {

    static final String OIL = "ENG-OIL-5W30-1L";
    static final String YEAR = String.valueOf(LocalDate.now(ZoneId.of("Asia/Seoul")).getYear());

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @PersistenceContext
    EntityManager entityManager;

    @MockitoBean
    ItemClient itemClient;

    @BeforeEach
    void itemsAreActive() {
        given(itemClient.lookup(anyCollection())).willAnswer(invocation -> {
            Collection<String> skus = invocation.getArgument(0);
            return skus.stream().map(sku -> item(sku, true)).toList();
        });
    }

    // ===== AD-API-01 =====

    @Test
    void 증가_조정은_재고를_더하고_조정번호_조정_기록_ADJUST_원장을_남긴다() throws Exception {
        adjust(OIL, "WH-HQ-001", "INCREASE", 5, "MISSING_INBOUND", "  입고 누락분  ", 0L)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.adjustmentNo").value("ADJ-" + YEAR + "-0001"))
                .andExpect(jsonPath("$.data.sku").value(OIL))
                .andExpect(jsonPath("$.data.warehouseCode").value("WH-HQ-001"))
                .andExpect(jsonPath("$.data.adjustType").value("INCREASE"))
                .andExpect(jsonPath("$.data.beforeQuantity").value(245))
                .andExpect(jsonPath("$.data.currentQuantity").value(250))
                .andExpect(jsonPath("$.data.delta").value(5))
                .andExpect(jsonPath("$.data.version").value(1));
        entityManager.flush();

        assertThat(stock("WH-HQ-001", OIL)).containsEntry("current_qty", 250).containsEntry("version", 1L);
        assertThat(stock("WH-HQ-001", OIL).get("last_adjusted_at")).isNotNull();
        Map<String, Object> movement = jdbcTemplate.queryForMap("""
                SELECT delta, qty_after, movement_type::text AS type, reason::text AS reason, source_type::text AS source,
                       memo, actor_employee_no, actor_name, adjustment_id IS NOT NULL AS linked
                FROM stock_movement WHERE source_no = ?""", "ADJ-" + YEAR + "-0001");
        assertThat(movement).containsEntry("delta", 5).containsEntry("qty_after", 250).containsEntry("type", "ADJUST")
                .containsEntry("reason", "MISSING_INBOUND").containsEntry("source", "ADJ").containsEntry("memo", "입고 누락분")
                .containsEntry("actor_employee_no", "DEV").containsEntry("linked", true);
        // 이동 이력 합계 = 현재고(NFR-09)
        assertThat(count("""
                SELECT sum(m.delta) FROM stock_movement m JOIN warehouse w ON w.id = m.warehouse_id
                WHERE w.code = 'WH-HQ-001' AND m.sku = 'ENG-OIL-5W30-1L'""")).isEqualTo(250);
    }

    @Test
    void 조정번호는_연도별로_이어진다() throws Exception {
        adjust(OIL, "WH-HQ-001", "DECREASE", 1, "DAMAGED", null, 0L)
                .andExpect(jsonPath("$.data.adjustmentNo").value("ADJ-" + YEAR + "-0001"));
        adjust(OIL, "WH-HQ-001", "DECREASE", 1, "DAMAGED", null, 1L)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.adjustmentNo").value("ADJ-" + YEAR + "-0002"))
                .andExpect(jsonPath("$.data.currentQuantity").value(243))
                .andExpect(jsonPath("$.data.version").value(2));
    }

    @Test
    void 감소_결과가_음수면_400이고_재고_조정_기록_원장_모두_그대로() throws Exception {
        adjust(OIL, "WH-HQ-001", "DECREASE", 246, "DAMAGED", null, 0L)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("ADJUSTMENT_NEGATIVE_RESULT"))
                .andExpect(jsonPath("$.error.details.currentQuantity").value(245));
        entityManager.flush();

        assertThat(stock("WH-HQ-001", OIL)).containsEntry("current_qty", 245).containsEntry("version", 0L);
        assertThat(count("SELECT count(*) FROM stock_adjustment")).isZero();
        assertThat(count("SELECT count(*) FROM stock_movement WHERE source_type = 'ADJ'")).isZero();
        // 실패한 조정은 번호를 쓰지 않는다
        adjust(OIL, "WH-HQ-001", "DECREASE", 245, "DAMAGED", null, 0L)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.adjustmentNo").value("ADJ-" + YEAR + "-0001"))
                .andExpect(jsonPath("$.data.currentQuantity").value(0));
    }

    @Test
    void 실사_일치는_조정_기록만_남고_원장은_없으며_version은_오른다() throws Exception {
        adjust(OIL, "WH-HQ-001", "STOCKTAKE", 245, "STOCKTAKE", null, 0L)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentQuantity").value(245))
                .andExpect(jsonPath("$.data.delta").value(0))
                .andExpect(jsonPath("$.data.version").value(1));
        entityManager.flush();

        assertThat(count("SELECT count(*) FROM stock_adjustment WHERE adjust_type = 'STOCKTAKE' AND before_qty = after_qty")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM stock_movement WHERE source_type = 'ADJ'")).isZero();
        assertThat(stock("WH-HQ-001", OIL).get("last_adjusted_at")).isNotNull();
        // 응답을 못 받은 화면이 같은 version으로 다시 보내면 409(실사 일치가 두 번 쌓이지 않음)
        adjust(OIL, "WH-HQ-001", "STOCKTAKE", 245, "STOCKTAKE", null, 0L)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("STOCK_VERSION_CONFLICT"));
    }

    @Test
    void 실사_보정은_센_수량이_최종_수량이고_차이만큼_원장을_남긴다() throws Exception {
        adjust(OIL, "WH-HQ-001", "STOCKTAKE", 240, "STOCKTAKE", null, 0L)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentQuantity").value(240))
                .andExpect(jsonPath("$.data.delta").value(-5));
        entityManager.flush();
        assertThat(count("SELECT delta FROM stock_movement WHERE source_type = 'ADJ'")).isEqualTo(-5);
    }

    @Test
    void version이_다르면_409와_지금_재고를_돌려주고_아무것도_바꾸지_않는다() throws Exception {
        adjust(OIL, "WH-HQ-001", "INCREASE", 1, "RETURNED", null, 3L)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("STOCK_VERSION_CONFLICT"))
                .andExpect(jsonPath("$.error.details.currentQuantity").value(245))
                .andExpect(jsonPath("$.error.details.version").value(0));
        // 행이 있는데 null(처음 보는 재고라고 생각함)
        adjust(OIL, "WH-HQ-001", "INCREASE", 1, "RETURNED", null, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.details.version").value(0));
        // 행이 없는데 version 값
        adjust("WPR-BLD-22", "WH-HQ-001", "INCREASE", 1, "RETURNED", null, 0L)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.details.currentQuantity").value(0))
                .andExpect(jsonPath("$.error.details.version").value(nullValue()));
        entityManager.flush();
        assertThat(count("SELECT count(*) FROM stock_adjustment")).isZero();
        assertThat(stock("WH-HQ-001", OIL)).containsEntry("current_qty", 245);
    }

    @Test
    void 재고_행이_없으면_version_null로_새로_만들고_원본으로_사본도_맞춘다() throws Exception {
        // WPR-BLD-22: 시드 사본은 비활성이지만 Item 원본은 활성(더 최신) → 조정 가능, 사본도 활성으로
        adjust("WPR-BLD-22", "WH-HQ-001", "INCREASE", 7, "MISSING_INBOUND", null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.beforeQuantity").value(0))
                .andExpect(jsonPath("$.data.currentQuantity").value(7))
                .andExpect(jsonPath("$.data.version").value(1));
        entityManager.flush();

        assertThat(stock("WH-HQ-001", "WPR-BLD-22")).containsEntry("current_qty", 7);
        assertThat(stock("WH-HQ-001", "WPR-BLD-22").get("safety_stock")).isNull();   // 부품 기본값 사용
        assertThat(jdbcTemplate.queryForObject("SELECT active FROM item_snapshot WHERE sku = 'WPR-BLD-22'", Boolean.class)).isTrue();
    }

    @Test
    void Item_원본에서_비활성_없음_장애면_조정하지_않는다() throws Exception {
        given(itemClient.lookup(anyCollection())).willReturn(List.of(item(OIL, false)));
        adjust(OIL, "WH-HQ-001", "INCREASE", 1, "RETURNED", null, 0L)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("ITEM_INACTIVE"))
                .andExpect(jsonPath("$.error.details.sku").value(OIL));

        given(itemClient.lookup(anyCollection())).willReturn(List.of());
        adjust(OIL, "WH-HQ-001", "INCREASE", 1, "RETURNED", null, 0L)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("ITEM_NOT_FOUND"));

        given(itemClient.lookup(anyCollection())).willThrow(new ItemUnavailableException("down", null));
        adjust(OIL, "WH-HQ-001", "INCREASE", 1, "RETURNED", null, 0L)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("ITEM_SERVICE_UNAVAILABLE"));

        entityManager.flush();
        assertThat(count("SELECT count(*) FROM stock_adjustment")).isZero();
        assertThat(stock("WH-HQ-001", OIL)).containsEntry("current_qty", 245).containsEntry("version", 0L);
    }

    @Test
    void 없는_창고는_404_비활성_창고는_400() throws Exception {
        adjust(OIL, "WH-HQ-999", "INCREASE", 1, "RETURNED", null, null)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_NOT_FOUND"));
        adjust(OIL, "wh-br-016", "INCREASE", 1, "RETURNED", null, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_INACTIVE"))
                .andExpect(jsonPath("$.error.details.warehouseCode").value("WH-BR-016"));
    }

    @Test
    void 필수값_누락과_유형별_수량_기타_메모는_400_VALIDATION_ERROR() throws Exception {
        post("{\"version\": null}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.sku").exists())
                .andExpect(jsonPath("$.error.details.warehouseCode").exists())
                .andExpect(jsonPath("$.error.details.adjustType").exists())
                .andExpect(jsonPath("$.error.details.quantity").exists())
                .andExpect(jsonPath("$.error.details.reason").exists());
        adjust(OIL, "WH-HQ-001", "MOVE", 1_000_001, "LOST", "가".repeat(501), 0L)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.adjustType").exists())
                .andExpect(jsonPath("$.error.details.quantity").exists())
                .andExpect(jsonPath("$.error.details.reason").exists())
                .andExpect(jsonPath("$.error.details.memo").exists());
        // 증가·감소는 1부터(실사는 0 허용), 기타는 메모 필수(공백뿐이면 없음), SKU 형식
        adjust("bad sku!", "WH-HQ-001", "DECREASE", 0, "OTHER", "   ", 0L)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.sku").exists())
                .andExpect(jsonPath("$.error.details.quantity").exists())
                .andExpect(jsonPath("$.error.details.memo").exists());
        // version 칸이 아예 없으면 "본 적 없음"과 구분할 수 없어 형식 오류
        post("""
                {"sku": "ENG-OIL-5W30-1L", "warehouseCode": "WH-HQ-001", "adjustType": "INCREASE", "quantity": 1,
                 "reason": "RETURNED"}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REQUEST_INVALID_FORMAT"));
        entityManager.flush();
        assertThat(count("SELECT count(*) FROM stock_adjustment")).isZero();
    }

    // ===== AD-API-02 =====

    @Test
    void 조정번호로_결과를_조회한다() throws Exception {
        adjust(OIL, "WH-HQ-001", "DECREASE", 3, "OTHER", "운송 중 파손", 0L).andExpect(status().isOk());

        mockMvc.perform(get("/api/stock-adjustments/{no}", "adj-" + YEAR + "-0001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.adjustmentNo").value("ADJ-" + YEAR + "-0001"))
                .andExpect(jsonPath("$.data.sku").value(OIL))
                .andExpect(jsonPath("$.data.itemName").value("엔진오일 5W-30 1L"))
                .andExpect(jsonPath("$.data.warehouseCode").value("WH-HQ-001"))
                .andExpect(jsonPath("$.data.warehouseName").exists())
                .andExpect(jsonPath("$.data.adjustType").value("DECREASE"))
                .andExpect(jsonPath("$.data.requestedQuantity").value(3))
                .andExpect(jsonPath("$.data.beforeQuantity").value(245))
                .andExpect(jsonPath("$.data.afterQuantity").value(242))
                .andExpect(jsonPath("$.data.delta").value(-3))
                .andExpect(jsonPath("$.data.reason").value("OTHER"))
                .andExpect(jsonPath("$.data.memo").value("운송 중 파손"))
                .andExpect(jsonPath("$.data.stocktakeMatched").value(false))
                .andExpect(jsonPath("$.data.actorEmployeeNo").value("DEV"))
                .andExpect(jsonPath("$.data.adjustedAt").value(matchesPattern(".*\\+09:00$")));

        mockMvc.perform(get("/api/stock-adjustments/ADJ-2000-9999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("ADJUSTMENT_NOT_FOUND"));
    }

    // ===== AD-API-03 =====

    @Test
    void 실사가_없으면_일치율은_null() throws Exception {
        mockMvc.perform(get("/api/stock-adjustments/stocktake-match-rate"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stocktakeCount").value(0))
                .andExpect(jsonPath("$.data.matchedCount").value(0))
                .andExpect(jsonPath("$.data.matchRate").value(nullValue()));
    }

    @Test
    void 일치율은_실사_중_변동_0의_비율이고_일반_조정은_세지_않는다() throws Exception {
        // 실사 3건(일치 2) + 일반 감소 1건 → 2/3 = 66.7
        adjust(OIL, "WH-HQ-001", "STOCKTAKE", 245, "STOCKTAKE", null, 0L).andExpect(status().isOk());
        adjust(OIL, "WH-HQ-001", "DECREASE", 5, "DAMAGED", null, 1L).andExpect(status().isOk());
        adjust(OIL, "WH-HQ-001", "STOCKTAKE", 240, "STOCKTAKE", null, 2L).andExpect(status().isOk());
        adjust(OIL, "WH-HQ-001", "STOCKTAKE", 238, "STOCKTAKE", null, 3L).andExpect(status().isOk());
        entityManager.flush();
        String today = LocalDate.now(ZoneId.of("Asia/Seoul")).toString();

        mockMvc.perform(get("/api/stock-adjustments/stocktake-match-rate"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stocktakeCount").value(3))
                .andExpect(jsonPath("$.data.matchedCount").value(2))
                .andExpect(jsonPath("$.data.matchRate").value(66.7));
        mockMvc.perform(get("/api/stock-adjustments/stocktake-match-rate").param("startDate", today).param("endDate", today))
                .andExpect(jsonPath("$.data.stocktakeCount").value(3))
                .andExpect(jsonPath("$.data.startDate").value(today));
        // 기간 밖(내일부터)이면 0건 → null
        mockMvc.perform(get("/api/stock-adjustments/stocktake-match-rate")
                        .param("startDate", LocalDate.parse(today).plusDays(1).toString()))
                .andExpect(jsonPath("$.data.stocktakeCount").value(0))
                .andExpect(jsonPath("$.data.matchRate").value(nullValue()));
    }

    @Test
    void 일치율_기간이_틀리면_400() throws Exception {
        mockMvc.perform(get("/api/stock-adjustments/stocktake-match-rate").param("startDate", "2026/12/01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.startDate").exists());
        mockMvc.perform(get("/api/stock-adjustments/stocktake-match-rate").param("endDate", "2026-02-30"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.endDate").exists());
        mockMvc.perform(get("/api/stock-adjustments/stocktake-match-rate")
                        .param("startDate", "2026-12-10").param("endDate", "2026-12-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.endDate").exists());
    }

    // ===== 도우미 =====

    static ItemData item(String sku, boolean active) {
        return new ItemData(sku, sku.equals(OIL) ? "엔진오일 5W-30 1L" : "부품 " + sku, "엔진/오일", ItemUnit.EA, 10, active,
                OffsetDateTime.parse("2026-12-17T10:00:00+09:00"));
    }

    private ResultActions adjust(String sku, String warehouseCode, String type, int quantity, String reason, String memo,
                                 Long version) throws Exception {
        return post("""
                {"sku": "%s", "warehouseCode": "%s", "adjustType": "%s", "quantity": %d, "reason": "%s", "memo": %s,
                 "version": %s}""".formatted(sku, warehouseCode, type, quantity, reason,
                memo == null ? "null" : "\"" + memo + "\"", version == null ? "null" : version));
    }

    private ResultActions post(String json) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post("/api/stock-adjustments")
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private Map<String, Object> stock(String warehouseCode, String sku) {
        return jdbcTemplate.queryForMap("""
                SELECT s.current_qty, s.version, s.safety_stock, s.last_adjusted_at
                FROM stock s JOIN warehouse w ON w.id = s.warehouse_id WHERE w.code = ? AND s.sku = ?""", warehouseCode, sku);
    }

    private int count(String sql) {
        Integer value = jdbcTemplate.queryForObject(sql, Integer.class);
        return value == null ? 0 : value;
    }
}
