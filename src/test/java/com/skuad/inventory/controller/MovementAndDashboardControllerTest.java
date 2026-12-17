package com.skuad.inventory.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

import com.skuad.inventory.TestcontainersConfiguration;
import com.skuad.inventory.dto.MovementListItemResponse;
import com.skuad.inventory.dto.MovementSearchRequest;
import com.skuad.inventory.global.response.PageResponse;
import com.skuad.inventory.global.security.LoginUser;
import com.skuad.inventory.global.security.UserRole;
import com.skuad.inventory.service.MovementSearchService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/**
 * MV-API-01 재고 이동 이력 목록 · KP-API-01 본사 대시보드 재고 지표 (FR-MV-03, FR-KP-01, DEC-112).
 * dev 시드: 초기 원장 752건(조정·초기 재고·시스템, 시드를 넣은 시각 = 테스트 시작 직전이라 기본 기간 30일 안), 조정 기록 없음.
 * 테스트마다 롤백. 지점 범위·권한은 SecurityConfigTest
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class MovementAndDashboardControllerTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    MovementSearchService movementSearchService;

    // ===== MV-API-01 이동 이력 =====

    @Test
    void 기본은_최근_30일_최신순_50건씩() throws Exception {
        mockMvc.perform(get("/api/stock-movements"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCount").value(752))
                .andExpect(jsonPath("$.data.totalPages").value(16))
                .andExpect(jsonPath("$.data.items", hasSize(50)))
                .andExpect(jsonPath("$.data.items[0].type").value("ADJUST"))
                .andExpect(jsonPath("$.data.items[0].reason").value("INITIAL_STOCK"))
                .andExpect(jsonPath("$.data.items[0].sourceType").value("SEED"))
                .andExpect(jsonPath("$.data.items[0].sourceNo").value(nullValue()))
                .andExpect(jsonPath("$.data.items[0].actorEmployeeNo").value("SYSTEM"))
                .andExpect(jsonPath("$.data.items[0].actorName").value("시스템"))
                .andExpect(jsonPath("$.data.items[0].movementId").isNumber())
                .andExpect(jsonPath("$.data.items[0].itemName").exists())
                .andExpect(jsonPath("$.data.items[0].warehouseName").exists());
    }

    @Test
    void 입고가_생기면_맨_위에_PO_번호와_담당자로_보인다() throws Exception {
        receive("PO-2026-0970", 5);
        mockMvc.perform(get("/api/stock-movements"))
                .andExpect(jsonPath("$.data.totalCount").value(753))
                .andExpect(jsonPath("$.data.items[0].type").value("INBOUND"))
                .andExpect(jsonPath("$.data.items[0].quantity").value(5))
                .andExpect(jsonPath("$.data.items[0].reason").value("PO_RECEIPT"))
                .andExpect(jsonPath("$.data.items[0].sourceType").value("PO"))
                .andExpect(jsonPath("$.data.items[0].sourceNo").value("PO-2026-0970"))
                .andExpect(jsonPath("$.data.items[0].actorEmployeeNo").value("HQ002"))
                .andExpect(jsonPath("$.data.items[0].actorName").value("박철수"))
                .andExpect(jsonPath("$.data.items[0].occurredAt").value(org.hamcrest.Matchers.endsWith("+09:00")));
        mockMvc.perform(get("/api/stock-movements").param("types", "INBOUND"))
                .andExpect(jsonPath("$.data.totalCount").value(1));
        mockMvc.perform(get("/api/stock-movements").param("sort", "type").param("direction", "asc"))   // 입고 → 출고 → 조정
                .andExpect(jsonPath("$.data.items[0].type").value("INBOUND"));
    }

    @Test
    void 창고_검색어_유형으로_거른다() throws Exception {
        mockMvc.perform(get("/api/stock-movements").param("warehouseCodes", "wh-br-001"))
                .andExpect(jsonPath("$.data.totalCount").value(8))
                .andExpect(jsonPath("$.data.items[*].warehouseCode", everyItem(is("WH-BR-001"))));
        mockMvc.perform(get("/api/stock-movements").param("keyword", "브레이크"))
                .andExpect(jsonPath("$.data.totalCount").value(135));
        mockMvc.perform(get("/api/stock-movements").param("types", "INBOUND", "OUTBOUND"))
                .andExpect(jsonPath("$.data.totalCount").value(0));
        mockMvc.perform(get("/api/stock-movements").param("warehouseCodes", "WH-BR-016"))   // 비활성 창고도 고를 수 있음
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCount").value(0));
        mockMvc.perform(get("/api/stock-movements").param("warehouseCodes", "WH-BR-999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_NOT_FOUND"));
    }

    @Test
    void 정렬() throws Exception {
        mockMvc.perform(get("/api/stock-movements").param("sort", "quantity"))   // 기본 방향은 desc
                .andExpect(jsonPath("$.data.items[0].sku").value("OIL-FLT-001"))
                .andExpect(jsonPath("$.data.items[0].quantity").value(432));
        mockMvc.perform(get("/api/stock-movements").param("sort", "name").param("direction", "asc"))
                .andExpect(jsonPath("$.data.items[0].itemName").value("CV조인트 (전륜)"));
    }

    @Test
    void 기간() throws Exception {
        mockMvc.perform(get("/api/stock-movements").param("startDate", "2026-01-01").param("endDate", "2026-01-31"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCount").value(0));
        mockMvc.perform(get("/api/stock-movements").param("startDate", "2026-02-01").param("endDate", "2026-01-31"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.endDate").exists());
        mockMvc.perform(get("/api/stock-movements").param("startDate", "2025-01-01").param("endDate", "2025-12-31"))   // 365일
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/stock-movements").param("startDate", "2025-01-01").param("endDate", "2026-01-01"))   // 366일
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.endDate").value("조회 기간은 최대 365일입니다."));
        String longAgo = LocalDate.now(SEOUL).minusDays(400).toString();
        mockMvc.perform(get("/api/stock-movements").param("startDate", longAgo))   // 종료일 없음 → 오류는 시작일 칸
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.startDate").exists());
        mockMvc.perform(get("/api/stock-movements").param("startDate", "2026-02-30"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.startDate").value("없는 날짜입니다."));
        mockMvc.perform(get("/api/stock-movements").param("endDate", "2026/12/16"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.endDate").exists());
    }

    @Test
    void 지점_사용자의_기본_조회는_자기_지점_이력만() {
        // 이동 원장은 지울 수 없어서(append-only 트리거) 토큰 경계 테스트 대신 롤백되는 여기서 서비스로 범위를 확인한다(PR #29 리뷰)
        MovementSearchRequest noFilter = new MovementSearchRequest(null, null, null, null, null, null, null, null, null);
        PageResponse<MovementListItemResponse> branch = movementSearchService.search(noFilter,
                new LoginUser("BR001", "지점", UserRole.BRANCH_STAFF, "WH-BR-001"));
        assertThat(branch.totalCount()).isEqualTo(8);
        assertThat(branch.items()).extracting(MovementListItemResponse::warehouseCode).containsOnly("WH-BR-001");
        PageResponse<MovementListItemResponse> headquarters = movementSearchService.search(noFilter,
                new LoginUser("HQ001", "본사", UserRole.HQ_STAFF, "HQ"));
        assertThat(headquarters.totalCount()).isEqualTo(752);
    }

    @Test
    void 허용하지_않은_조건은_400() throws Exception {
        mockMvc.perform(get("/api/stock-movements").param("size", "10"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.size").exists());
        mockMvc.perform(get("/api/stock-movements").param("sort", "sku"))
                .andExpect(jsonPath("$.error.details.sort").exists());
        mockMvc.perform(get("/api/stock-movements").param("types", "FIELD_USE"))
                .andExpect(jsonPath("$.error.details.types").exists());
    }

    // ===== KP-API-01 본사 대시보드 =====

    @Test
    void 대시보드는_부족_없음_조정_건수와_최근_7일_활동() throws Exception {
        String today = LocalDate.now(SEOUL).toString();
        mockMvc.perform(get("/api/inventory/dashboard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.shortageCount").value(110))
                .andExpect(jsonPath("$.data.outOfStockCount").value(49))
                .andExpect(jsonPath("$.data.recentAdjustmentCount").value(0))
                .andExpect(jsonPath("$.data.daily", hasSize(7)))
                .andExpect(jsonPath("$.data.daily[0].date").value(LocalDate.now(SEOUL).minusDays(6).toString()))
                .andExpect(jsonPath("$.data.daily[6].date").value(today))
                .andExpect(jsonPath("$.data.daily[6].inboundQuantity").value(0))   // 시드 초기 재고는 조정 유형이라 입고가 아님
                .andExpect(jsonPath("$.data.asOf").value(org.hamcrest.Matchers.endsWith("+09:00")));

        receive("PO-2026-0971", 5);
        jdbcTemplate.update("""
                INSERT INTO stock_adjustment (adjustment_no, warehouse_id, sku, adjust_type, requested_qty, before_qty, after_qty,
                                              reason, actor_employee_no, actor_name)
                SELECT 'ADJ-2026-0001', id, 'BRK-PAD-FR-001', 'INCREASE', 1, 18, 19, 'RETURNED', 'HQ002', '박철수'
                FROM warehouse WHERE code = 'WH-HQ-001'""");
        mockMvc.perform(get("/api/inventory/dashboard"))
                .andExpect(jsonPath("$.data.recentAdjustmentCount").value(1))
                .andExpect(jsonPath("$.data.daily[6].inboundQuantity").value(5))
                .andExpect(jsonPath("$.data.daily[6].outboundQuantity").value(0))
                .andExpect(jsonPath("$.data.daily[6].adjustmentCount").value(1));
    }

    @Test
    void 일별_활동은_서울_날짜별로_나눠_담고_7일_밖은_뺀다() throws Exception {
        // 여러 날짜·자정 근처 시각을 넣어 날짜 나누기와 출고 합계를 확인한다(PR #29 리뷰). 같은 날 다른 활동은 없음(테스트마다 롤백)
        LocalDate today = LocalDate.now(SEOUL);
        insertMovement("WH-HQ-001", "INBOUND", "PO_RECEIPT", 7, today.minusDays(2).atTime(10, 0));
        insertMovement("WH-HQ-002", "OUTBOUND", "SO_SHIPMENT", -3, today.minusDays(1).atTime(9, 0));
        insertMovement("WH-HQ-003", "INBOUND", "PO_RECEIPT", 4, today.minusDays(4).atTime(0, 30));      // UTC로는 그 전날 15:30
        insertMovement("WH-HQ-004", "OUTBOUND", "SO_SHIPMENT", -2, today.minusDays(3).atTime(23, 30));  // UTC로는 같은 날 14:30
        insertMovement("WH-HQ-005", "INBOUND", "PO_RECEIPT", 100, today.minusDays(7).atTime(12, 0));    // 7일 밖
        jdbcTemplate.update("""
                INSERT INTO stock_adjustment (adjustment_no, warehouse_id, sku, adjust_type, requested_qty, before_qty, after_qty,
                                              reason, actor_employee_no, actor_name, created_at)
                SELECT 'ADJ-2026-0002', id, 'BRK-PAD-FR-001', 'INCREASE', 1, 18, 19, 'RETURNED', 'HQ002', '박철수', ?
                FROM warehouse WHERE code = 'WH-HQ-001'""", seoul(today.minusDays(5).atTime(11, 0)));

        long[][] expected = {   // 오래된 날부터 {입고, 출고, 조정}
                {0, 0, 0}, {0, 0, 1}, {4, 0, 0}, {0, 2, 0}, {7, 0, 0}, {0, 3, 0}, {0, 0, 0}};
        ResultActions result = mockMvc.perform(get("/api/inventory/dashboard"));
        for (int i = 0; i < expected.length; i++) {
            result.andExpect(jsonPath("$.data.daily[" + i + "].date").value(today.minusDays(6 - i).toString()))
                    .andExpect(jsonPath("$.data.daily[" + i + "].inboundQuantity").value(expected[i][0]))
                    .andExpect(jsonPath("$.data.daily[" + i + "].outboundQuantity").value(expected[i][1]))
                    .andExpect(jsonPath("$.data.daily[" + i + "].adjustmentCount").value(expected[i][2]));
        }
    }

    /**
     * 원장에 직접 한 줄(시각 지정). 출처는 시드 형식(주문·조정 기록 없이 넣을 수 있는 유일한 형식)인데 시드는 (창고, SKU)당 한 줄이라
     * 시드 재고가 없는 부품(WPR-BLD-22)을 창고마다 한 줄씩 넣는다
     */
    private void insertMovement(String warehouseCode, String type, String reason, int delta, LocalDateTime seoulTime) {
        jdbcTemplate.update("""
                INSERT INTO stock_movement (warehouse_id, sku, delta, qty_after, movement_type, reason, source_type,
                                            actor_employee_no, actor_name, occurred_at)
                SELECT id, 'WPR-BLD-22', ?, 100, CAST(? AS movement_type), CAST(? AS movement_reason), 'SEED',
                       'SYSTEM', '시스템', ?
                FROM warehouse WHERE code = ?""", delta, type, reason, seoul(seoulTime), warehouseCode);
    }

    private static OffsetDateTime seoul(LocalDateTime seoulTime) {
        return seoulTime.atZone(SEOUL).toOffsetDateTime();
    }

    private void receive(String orderNo, int quantity) throws Exception {
        mockMvc.perform(post("/internal/inventory/stock-changes").contentType(MediaType.APPLICATION_JSON).content("""
                        {"changeType": "PO_RECEIVE", "orderNo": "%s", "warehouseCode": "WH-HQ-001",
                         "businessDate": "2026-12-16", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                         "lines": [{"lineNo": 1, "sku": "BRK-PAD-FR-001", "quantity": %d}]}
                        """.formatted(orderNo, quantity)))
                .andExpect(status().isOk());
    }
}
