package com.skuad.inventory.controller;

import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.ZoneId;

import com.skuad.inventory.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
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

    private void receive(String orderNo, int quantity) throws Exception {
        mockMvc.perform(post("/internal/inventory/stock-changes").contentType(MediaType.APPLICATION_JSON).content("""
                        {"changeType": "PO_RECEIVE", "orderNo": "%s", "warehouseCode": "WH-HQ-001",
                         "businessDate": "2026-12-16", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                         "lines": [{"lineNo": 1, "sku": "BRK-PAD-FR-001", "quantity": %d}]}
                        """.formatted(orderNo, quantity)))
                .andExpect(status().isOk());
    }
}
