package com.skuad.inventory.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.skuad.inventory.TestcontainersConfiguration;
import com.skuad.inventory.client.ItemClient;
import com.skuad.inventory.client.ItemClient.ItemData;
import com.skuad.inventory.client.ItemClient.ItemUnavailableException;
import com.skuad.inventory.client.SalesClient;
import com.skuad.inventory.client.SalesClient.ReplenishOutcome;
import com.skuad.inventory.client.SalesClient.ReplenishRequest;
import com.skuad.inventory.domain.ItemUnit;
import com.skuad.inventory.domain.UserRoleFixture;
import com.skuad.inventory.dto.StockUsageRequest;
import com.skuad.inventory.global.error.BusinessException;
import com.skuad.inventory.service.AutoReplenisher;
import com.skuad.inventory.service.StockUsageService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.annotation.Transactional;

/**
 * US-API-01 현장 사용 출고 + SO-API-12 자동 발주 호출 (FR-US-01~03, DEC-92·95·114·117). Item·Sales는 가짜.
 * dev(토큰 없음)는 시연 계정 BR002 정민수 · 강남 지점 WH-BR-001. 클래스 전체 @Transactional(롤백), 자동 재시도는 1시간으로 늦춰 직접 부른다.
 * 시드 WH-BR-001: OIL-FLT-001 45개(창고별 안전재고 25), BAT-12V-60 5개(8), WPR-BLD-22는 재고 행 없음
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "inventory.sales.replenish-retry-check-ms=3600000")
@Transactional
class StockUsageControllerTest {

    static final String YEAR = String.valueOf(LocalDate.now(ZoneId.of("Asia/Seoul")).getYear());
    static final ReplenishOutcome UNKNOWN = new ReplenishOutcome.Unknown("timeout");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    AutoReplenisher autoReplenisher;

    @Autowired
    StockUsageService stockUsageService;

    @PersistenceContext
    EntityManager entityManager;

    @MockitoBean
    ItemClient itemClient;

    @MockitoBean
    SalesClient salesClient;

    @BeforeEach
    void itemsAreActive() {
        given(itemClient.lookup(anyCollection())).willAnswer(invocation -> {
            Collection<String> skus = invocation.getArgument(0);
            return skus.stream().map(sku -> item(sku, true)).toList();
        });
    }

    // ===== 출고 =====

    @Test
    void 지점_재고를_줄이고_사용_기록과_FIELD_USE_원장을_남기며_안전재고_이상이면_발주하지_않는다() throws Exception {
        use(UUID.randomUUID(), "OIL-FLT-001", 5, "REPAIR", "  리프트 3번  ")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.usageNo").value("USE-" + YEAR + "-0001"))
                .andExpect(jsonPath("$.data.sku").value("OIL-FLT-001"))
                .andExpect(jsonPath("$.data.warehouseCode").value("WH-BR-001"))
                .andExpect(jsonPath("$.data.quantity").value(5))
                .andExpect(jsonPath("$.data.currentQuantity").value(40))
                .andExpect(jsonPath("$.data.safetyStock").value(25))
                .andExpect(jsonPath("$.data.autoReplenish.status").value("NOT_NEEDED"))
                .andExpect(jsonPath("$.data.autoReplenish.soNumber").value(nullValue()))
                .andExpect(jsonPath("$.data.autoReplenish.errorCode").value(nullValue()));
        entityManager.flush();

        verify(salesClient, never()).autoReplenish(any());
        assertThat(stock("WH-BR-001", "OIL-FLT-001")).isEqualTo(40);
        Map<String, Object> movement = jdbcTemplate.queryForMap("""
                SELECT delta, qty_after, movement_type::text AS type, reason::text AS reason, source_type::text AS source,
                       memo, actor_employee_no, actor_name, usage_id IS NOT NULL AS linked
                FROM stock_movement WHERE source_no = ?""", "USE-" + YEAR + "-0001");
        assertThat(movement).containsEntry("delta", -5).containsEntry("qty_after", 40).containsEntry("type", "FIELD_USE")
                .containsEntry("reason", "REPAIR").containsEntry("source", "USE").containsEntry("memo", "리프트 3번")
                .containsEntry("actor_employee_no", "BR002").containsEntry("actor_name", "정민수").containsEntry("linked", true);
        assertThat(count("""
                SELECT sum(m.delta) FROM stock_movement m JOIN warehouse w ON w.id = m.warehouse_id
                WHERE w.code = 'WH-BR-001' AND m.sku = 'OIL-FLT-001'""")).isEqualTo(40);   // 이력 합계 = 현재고
        // 이동 이력에서 FIELD_USE로 거를 수 있다
        mockMvc.perform(get("/api/stock-movements").param("types", "FIELD_USE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].sourceNo").value("USE-" + YEAR + "-0001"))
                .andExpect(jsonPath("$.data.items[0].type").value("FIELD_USE"));
    }

    @Test
    void 안전재고보다_적어지면_부족분만큼_자동_발주를_요청하고_CREATED와_SO_번호를_돌려준다() throws Exception {
        given(salesClient.autoReplenish(any())).willReturn(new ReplenishOutcome.Ordered("SO-2026-0100", true));

        use(UUID.randomUUID(), "OIL-FLT-001", 25, "EXCHANGE", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentQuantity").value(20))
                .andExpect(jsonPath("$.data.autoReplenish.status").value("CREATED"))
                .andExpect(jsonPath("$.data.autoReplenish.soNumber").value("SO-2026-0100"))
                .andExpect(jsonPath("$.data.autoReplenish.errorCode").value(nullValue()));

        ArgumentCaptor<ReplenishRequest> sent = ArgumentCaptor.forClass(ReplenishRequest.class);
        verify(salesClient).autoReplenish(sent.capture());
        assertThat(sent.getValue()).isEqualTo(new ReplenishRequest("USE-" + YEAR + "-0001", "WH-BR-001", "OIL-FLT-001", 5,
                new ReplenishRequest.RequestedBy("BR002", "정민수")));   // 25 − 20 = 5, 요청자는 로그인 사용자(DEC-114)
        entityManager.flush();
        assertThat(usage("USE-" + YEAR + "-0001")).containsEntry("replenish_status", "CREATED").containsEntry("so_number", "SO-2026-0100");
    }

    @Test
    void 진행_중인_SO에_연결되면_EXISTING() throws Exception {
        given(salesClient.autoReplenish(any())).willReturn(new ReplenishOutcome.Ordered("SO-2026-0007", false));

        use(UUID.randomUUID(), "OIL-FLT-001", 25, "REPAIR", null)
                .andExpect(jsonPath("$.data.autoReplenish.status").value("EXISTING"))
                .andExpect(jsonPath("$.data.autoReplenish.soNumber").value("SO-2026-0007"));
    }

    @Test
    void 결과를_모르면_즉시_한_번_더_보내고_그래도_모르면_보류로_PENDING() throws Exception {
        given(salesClient.autoReplenish(any())).willReturn(UNKNOWN);

        use(UUID.randomUUID(), "OIL-FLT-001", 25, "REPAIR", null)
                .andExpect(status().isOk())   // 출고는 완료
                .andExpect(jsonPath("$.data.currentQuantity").value(20))
                .andExpect(jsonPath("$.data.autoReplenish.status").value("PENDING"))
                .andExpect(jsonPath("$.data.autoReplenish.soNumber").value(nullValue()));

        verify(salesClient, times(2)).autoReplenish(any());
        entityManager.flush();
        Map<String, Object> row = usage("USE-" + YEAR + "-0001");
        assertThat(row).containsEntry("replenish_status", "PENDING").containsEntry("replenish_retries", 0);
        assertThat((Double) row.get("wait_seconds")).isBetween(290.0, 310.0);   // 5분 뒤 재시도
    }

    @Test
    void 즉시_재시도에서_성공하면_CREATED() throws Exception {
        given(salesClient.autoReplenish(any())).willReturn(UNKNOWN, new ReplenishOutcome.Ordered("SO-2026-0101", true));

        use(UUID.randomUUID(), "OIL-FLT-001", 25, "REPAIR", null)
                .andExpect(jsonPath("$.data.autoReplenish.status").value("CREATED"))
                .andExpect(jsonPath("$.data.autoReplenish.soNumber").value("SO-2026-0101"));
        verify(salesClient, times(2)).autoReplenish(any());
    }

    @Test
    void 부품_창고_업무_오류면_FAILED와_Sales_오류_코드() throws Exception {
        given(salesClient.autoReplenish(any())).willReturn(new ReplenishOutcome.Rejected(400, "SO_SUPPLY_WAREHOUSE_INVALID"));

        use(UUID.randomUUID(), "OIL-FLT-001", 25, "REPAIR", null)
                .andExpect(jsonPath("$.data.autoReplenish.status").value("FAILED"))
                .andExpect(jsonPath("$.data.autoReplenish.errorCode").value("SO_SUPPLY_WAREHOUSE_INVALID"))
                .andExpect(jsonPath("$.data.autoReplenish.soNumber").value(nullValue()));
        verify(salesClient, times(1)).autoReplenish(any());   // 업무 오류는 다시 보내지 않음
    }

    @Test
    void 요청_검증_오류는_처음이면_FAILED_앞서_결과를_몰랐으면_확인_필요이고_모바일엔_PENDING() throws Exception {
        given(salesClient.autoReplenish(any())).willReturn(new ReplenishOutcome.Rejected(400, "VALIDATION_ERROR"));
        use(UUID.randomUUID(), "OIL-FLT-001", 1, "REPAIR", null);   // 44 → 안전재고 이상, 발주 없음
        use(UUID.randomUUID(), "OIL-FLT-001", 20, "REPAIR", null)   // 24 < 25
                .andExpect(jsonPath("$.data.autoReplenish.status").value("FAILED"))
                .andExpect(jsonPath("$.data.autoReplenish.errorCode").value("VALIDATION_ERROR"));

        given(salesClient.autoReplenish(any())).willReturn(UNKNOWN, new ReplenishOutcome.Rejected(400, "VALIDATION_ERROR"));
        use(UUID.randomUUID(), "OIL-FLT-001", 1, "REPAIR", null)    // 앞 시도의 결과를 모름 → 그때 주문이 생겼을 수 있음
                .andExpect(jsonPath("$.data.autoReplenish.status").value("PENDING"))
                .andExpect(jsonPath("$.data.autoReplenish.errorCode").value(nullValue()));
        entityManager.flush();
        assertThat(usage("USE-" + YEAR + "-0003")).containsEntry("replenish_status", "CHECK_REQUIRED");
    }

    @Test
    void 권한_오류_키_불일치는_확인_필요() throws Exception {
        given(salesClient.autoReplenish(any())).willReturn(new ReplenishOutcome.Rejected(403, "AUTH_ACCESS_DENIED"));
        use(UUID.randomUUID(), "OIL-FLT-001", 25, "REPAIR", null)
                .andExpect(jsonPath("$.data.autoReplenish.status").value("PENDING"));
        entityManager.flush();
        assertThat(usage("USE-" + YEAR + "-0001")).containsEntry("replenish_status", "CHECK_REQUIRED");
        verify(salesClient, times(1)).autoReplenish(any());
    }

    // ===== 같은 requestId =====

    @Test
    void 같은_requestId는_재고를_다시_줄이지_않고_처음_값과_지금의_자동_발주_상태를_돌려준다() throws Exception {
        UUID requestId = UUID.randomUUID();
        given(salesClient.autoReplenish(any())).willReturn(UNKNOWN);
        use(requestId, "OIL-FLT-001", 25, "REPAIR", null).andExpect(jsonPath("$.data.autoReplenish.status").value("PENDING"));

        // 5분 뒤 재시도에서 주문이 만들어졌다고 하자
        entityManager.flush();
        jdbcTemplate.update("UPDATE stock_usage SET replenish_next_at = now() - interval '1 second'");
        given(salesClient.autoReplenish(any())).willReturn(new ReplenishOutcome.Ordered("SO-2026-0102", true));
        autoReplenisher.retryDue();

        use(requestId, " oil-flt-001 ", 25, "REPAIR", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.usageNo").value("USE-" + YEAR + "-0001"))
                .andExpect(jsonPath("$.data.currentQuantity").value(20))
                .andExpect(jsonPath("$.data.autoReplenish.status").value("CREATED"))
                .andExpect(jsonPath("$.data.autoReplenish.soNumber").value("SO-2026-0102"));
        entityManager.flush();
        assertThat(stock("WH-BR-001", "OIL-FLT-001")).isEqualTo(20);
        assertThat(count("SELECT count(*) FROM stock_usage")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM stock_movement WHERE source_type = 'USE'")).isEqualTo(1);
    }

    @Test
    void 같은_requestId에_다른_내용이면_422이고_재고는_그대로() throws Exception {
        UUID requestId = UUID.randomUUID();
        use(requestId, "OIL-FLT-001", 5, "REPAIR", null).andExpect(status().isOk());

        use(requestId, "OIL-FLT-001", 6, "REPAIR", null)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.code").value("STOCK_USAGE_KEY_MISMATCH"))
                .andExpect(jsonPath("$.error.details.original.usageNo").value("USE-" + YEAR + "-0001"))
                .andExpect(jsonPath("$.error.details.original.quantity").value(5));
        entityManager.flush();
        assertThat(stock("WH-BR-001", "OIL-FLT-001")).isEqualTo(40);
    }

    @Test
    void 다른_지점의_requestId면_처음_요청_내용을_보여_주지_않고_422만() throws Exception {
        UUID requestId = UUID.randomUUID();
        use(requestId, "OIL-FLT-001", 5, "REPAIR", null).andExpect(status().isOk());   // 강남(WH-BR-001) 직원의 출고

        BusinessException thrown = org.assertj.core.api.Assertions.catchThrowableOfType(BusinessException.class,
                () -> stockUsageService.register(new StockUsageRequest(requestId.toString(), "OIL-FLT-001", 5, "REPAIR", null),
                        UserRoleFixture.branchStaff("WH-BR-002")));
        assertThat(thrown.getErrorCode().code()).isEqualTo("STOCK_USAGE_KEY_MISMATCH");
        assertThat(thrown.getDetails()).isNull();   // 다른 지점의 usageNo·SKU·수량이 새지 않음
        entityManager.flush();
        assertThat(count("SELECT count(*) FROM stock_usage")).isEqualTo(1);   // 다른 지점 재고는 줄지 않음
        assertThat(stock("WH-BR-001", "OIL-FLT-001")).isEqualTo(40);
    }

    // ===== 거절 =====

    @Test
    void 재고가_모자라면_409이고_아무것도_바뀌지_않으며_번호도_쓰지_않는다() throws Exception {
        use(UUID.randomUUID(), "BAT-12V-60", 6, "REPAIR", null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("STOCK_INSUFFICIENT"))
                .andExpect(jsonPath("$.error.details.lines[0].currentQuantity").value(5));
        use(UUID.randomUUID(), "WPR-BLD-22", 1, "REPAIR", null)   // 재고 행이 없으면 0으로 봄
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.details.lines[0].currentQuantity").value(0));
        entityManager.flush();
        assertThat(stock("WH-BR-001", "BAT-12V-60")).isEqualTo(5);
        assertThat(count("SELECT count(*) FROM stock_usage")).isZero();
        use(UUID.randomUUID(), "BAT-12V-60", 5, "REPAIR", null)   // 성공한 첫 출고가 0001
                .andExpect(jsonPath("$.data.usageNo").value("USE-" + YEAR + "-0001"));
    }

    @Test
    void Item_원본에서_비활성_없음_장애면_출고하지_않는다() throws Exception {
        given(itemClient.lookup(anyCollection())).willReturn(List.of(item("OIL-FLT-001", false)));
        use(UUID.randomUUID(), "OIL-FLT-001", 1, "REPAIR", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("ITEM_INACTIVE"));
        given(itemClient.lookup(anyCollection())).willReturn(List.of());
        use(UUID.randomUUID(), "OIL-FLT-001", 1, "REPAIR", null)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("ITEM_NOT_FOUND"));
        given(itemClient.lookup(anyCollection())).willThrow(new ItemUnavailableException("down", null));
        use(UUID.randomUUID(), "OIL-FLT-001", 1, "REPAIR", null)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("ITEM_SERVICE_UNAVAILABLE"));
        entityManager.flush();
        assertThat(stock("WH-BR-001", "OIL-FLT-001")).isEqualTo(45);
    }

    @Test
    void 비활성_지점은_400_WAREHOUSE_INACTIVE() {
        // WH-BR-016은 시드에서 비활성(폐점 지점). 그 지점 직원이 보낸 경우
        StockUsageRequest request = new StockUsageRequest(UUID.randomUUID().toString(), "OIL-FLT-001", 1, "REPAIR", null);
        assertThat(org.assertj.core.api.Assertions.catchThrowableOfType(BusinessException.class,
                () -> stockUsageService.register(request, UserRoleFixture.branchStaff("WH-BR-016"))).getErrorCode().code())
                .isEqualTo("WAREHOUSE_INACTIVE");
    }

    @Test
    void 입력값이_틀리면_400_VALIDATION_ERROR() throws Exception {
        post("{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.requestId").exists())
                .andExpect(jsonPath("$.error.details.sku").exists())
                .andExpect(jsonPath("$.error.details.quantity").exists())
                .andExpect(jsonPath("$.error.details.reason").exists());
        post("""
                {"requestId": "not-a-uuid", "sku": "OIL-FLT-001", "quantity": 0, "reason": "LOST", "memo": "%s"}"""
                .formatted("가".repeat(201)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.requestId").exists())
                .andExpect(jsonPath("$.error.details.quantity").exists())
                .andExpect(jsonPath("$.error.details.reason").exists())
                .andExpect(jsonPath("$.error.details.memo").exists());
        use(UUID.randomUUID(), "bad sku!", 1, "OTHER", "   ")   // 기타는 메모 필수(공백뿐이면 없음), SKU 형식
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.sku").exists())
                .andExpect(jsonPath("$.error.details.memo").exists());
    }

    // ===== 보류 재시도 =====

    @Test
    void 보류는_5분마다_다시_보내고_12번을_넘기면_확인_필요() throws Exception {
        given(salesClient.autoReplenish(any())).willReturn(UNKNOWN);
        use(UUID.randomUUID(), "OIL-FLT-001", 25, "REPAIR", null);
        entityManager.flush();

        jdbcTemplate.update("UPDATE stock_usage SET replenish_next_at = now() - interval '1 second'");
        autoReplenisher.retryDue();
        entityManager.flush();
        Map<String, Object> row = usage("USE-" + YEAR + "-0001");
        assertThat(row).containsEntry("replenish_status", "PENDING").containsEntry("replenish_retries", 1);
        assertThat((Double) row.get("wait_seconds")).isBetween(290.0, 310.0);

        jdbcTemplate.update("UPDATE stock_usage SET replenish_retries = 11, replenish_next_at = now() - interval '1 second'");
        entityManager.clear();
        autoReplenisher.retryDue();
        entityManager.flush();
        assertThat(usage("USE-" + YEAR + "-0001")).containsEntry("replenish_status", "CHECK_REQUIRED").containsEntry("replenish_retries", 12);
        verify(salesClient, times(4)).autoReplenish(any());   // 처음 2번 + 재시도 2번

        // 시각이 안 된 보류는 건드리지 않는다
        given(salesClient.autoReplenish(any())).willReturn(UNKNOWN);
        use(UUID.randomUUID(), "OIL-FLT-001", 1, "REPAIR", null);
        entityManager.flush();
        autoReplenisher.retryDue();
        verify(salesClient, times(6)).autoReplenish(any());
    }

    @Test
    void 다른_쪽이_먼저_확인_필요를_남겼어도_주문_번호를_받으면_CREATED로_바꾼다() throws Exception {
        given(salesClient.autoReplenish(any())).willReturn(UNKNOWN);
        use(UUID.randomUUID(), "OIL-FLT-001", 25, "REPAIR", null);
        entityManager.flush();
        jdbcTemplate.update("UPDATE stock_usage SET replenish_retries = 11, replenish_next_at = now() - interval '1 second'");
        entityManager.clear();
        // 재시도가 Sales 응답을 기다리는 사이 다른 실행이 마지막 재시도의 "결과 모름"으로 확인 필요를 먼저 기록한 상황
        given(salesClient.autoReplenish(any())).willAnswer(invocation -> {
            jdbcTemplate.update("""
                    UPDATE stock_usage SET replenish_status = 'CHECK_REQUIRED', replenish_retries = 12, replenish_next_at = NULL""");
            entityManager.clear();
            return new ReplenishOutcome.Ordered("SO-2026-0103", true);
        });

        autoReplenisher.retryDue();
        entityManager.flush();

        assertThat(usage("USE-" + YEAR + "-0001")).containsEntry("replenish_status", "CREATED").containsEntry("so_number", "SO-2026-0103");
    }

    // ===== 도우미 =====

    static ItemData item(String sku, boolean active) {
        return new ItemData(sku, "부품 " + sku, "엔진/필터", ItemUnit.EA, 10, active, OffsetDateTime.parse("2026-12-17T10:00:00+09:00"));
    }

    private ResultActions use(UUID requestId, String sku, int quantity, String reason, String memo) throws Exception {
        return post("""
                {"requestId": "%s", "sku": "%s", "quantity": %d, "reason": "%s", "memo": %s}""".formatted(requestId, sku, quantity,
                reason, memo == null ? "null" : "\"" + memo + "\""));
    }

    private ResultActions post(String json) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post("/api/stock-usages").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private int stock(String warehouseCode, String sku) {
        Integer value = jdbcTemplate.queryForObject("""
                SELECT s.current_qty FROM stock s JOIN warehouse w ON w.id = s.warehouse_id
                WHERE w.code = ? AND s.sku = ?""", Integer.class, warehouseCode, sku);
        return value == null ? 0 : value;
    }

    private Map<String, Object> usage(String usageNo) {
        return jdbcTemplate.queryForMap("""
                SELECT replenish_status::text AS replenish_status, so_number, replenish_retries,
                       EXTRACT(EPOCH FROM (replenish_next_at - now()))::float8 AS wait_seconds
                FROM stock_usage WHERE usage_no = ?""", usageNo);
    }

    private int count(String sql) {
        Integer value = jdbcTemplate.queryForObject(sql, Integer.class);
        return value == null ? 0 : value;
    }
}
