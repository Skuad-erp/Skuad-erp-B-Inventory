package com.skuad.inventory.controller;

import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.Collections;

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
 * ST-API-01 재고 목록 · ST-API-02 상단 지표 (FR-ST-01~03). dev 시드: 재고 801행(고유 SKU 40),
 * 상태 정상 613 · 부족 110 · 없음 49 · 과잉 29, 모든 행에 창고별 안전재고가 있고 조정 기록은 없다.
 * 테스트마다 롤백. 지점 범위·권한은 SecurityConfigTest
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class StockSearchControllerTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    // ===== ST-API-01 목록 =====

    @Test
    void 기본은_부품명_오름차순으로_20행씩() throws Exception {
        mockMvc.perform(get("/api/stocks"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCount").value(801))
                .andExpect(jsonPath("$.data.totalPages").value(41))
                .andExpect(jsonPath("$.data.items", hasSize(20)))
                // 부품명이 같으면 SKU → 창고 코드 순 (영문 C가 한글보다 앞, 코드 순서 정렬)
                .andExpect(jsonPath("$.data.items[0].itemName").value("CV조인트 (전륜)"))
                .andExpect(jsonPath("$.data.items[0].warehouseCode").value("WH-HQ-001"))
                .andExpect(jsonPath("$.data.items[1].warehouseCode").value("WH-HQ-002"))
                .andExpect(jsonPath("$.data.items[0].sku").value("CV-JNT-FR-01"))
                .andExpect(jsonPath("$.data.items[0].warehouseName").value("서울 창고"))
                .andExpect(jsonPath("$.data.items[0].itemActive").value(true))
                .andExpect(jsonPath("$.data.items[0].safetyStockSource").value("WAREHOUSE"))
                .andExpect(jsonPath("$.data.items[0].lastAdjustedAt").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void 한_행에는_적용_안전재고와_출처_상태_보관_위치가_있다() throws Exception {
        mockMvc.perform(get("/api/stocks").param("keyword", "BRK-PAD-FR-001").param("warehouseCodes", "WH-HQ-001"))
                .andExpect(jsonPath("$.data.totalCount").value(1))
                .andExpect(jsonPath("$.data.items[0].itemName").value("브레이크 패드 (전륜)"))
                .andExpect(jsonPath("$.data.items[0].category").value("제동"))
                .andExpect(jsonPath("$.data.items[0].currentQuantity").value(18))
                .andExpect(jsonPath("$.data.items[0].safetyStock").value(25))
                .andExpect(jsonPath("$.data.items[0].status").value("SHORTAGE"))
                .andExpect(jsonPath("$.data.items[0].location").value("B-1-05"));

        // 창고별 값을 비우면 부품 기본값(25)과 출처 ITEM_DEFAULT
        jdbcTemplate.update("""
                UPDATE stock SET safety_stock = NULL
                WHERE sku = 'BRK-PAD-FR-001' AND warehouse_id = (SELECT id FROM warehouse WHERE code = 'WH-HQ-001')""");
        mockMvc.perform(get("/api/stocks").param("keyword", "BRK-PAD-FR-001").param("warehouseCodes", "WH-HQ-001"))
                .andExpect(jsonPath("$.data.items[0].safetyStock").value(25))
                .andExpect(jsonPath("$.data.items[0].safetyStockSource").value("ITEM_DEFAULT"));
    }

    @Test
    void 검색어는_부품명과_SKU를_대소문자_없이_찾는다() throws Exception {
        mockMvc.perform(get("/api/stocks").param("keyword", "브레이크"))
                .andExpect(jsonPath("$.data.totalCount").value(143));
        mockMvc.perform(get("/api/stocks").param("keyword", " brk-pad "))
                .andExpect(jsonPath("$.data.totalCount").value(90));
        mockMvc.perform(get("/api/stocks").param("keyword", "%"))   // 글자 그대로
                .andExpect(jsonPath("$.data.totalCount").value(0));
    }

    @Test
    void 창고와_상태는_여러_개_고를_수_있다() throws Exception {
        mockMvc.perform(get("/api/stocks").param("warehouseCodes", "wh-br-001", "WH-BR-002"))   // 되풀이
                .andExpect(jsonPath("$.data.totalCount").value(18));
        mockMvc.perform(get("/api/stocks").param("warehouseCodes", "WH-BR-001,WH-BR-002"))   // 쉼표
                .andExpect(jsonPath("$.data.totalCount").value(18));
        mockMvc.perform(get("/api/stocks").param("status", "OUT"))
                .andExpect(jsonPath("$.data.totalCount").value(49))
                .andExpect(jsonPath("$.data.items[*].status", everyItem(is("OUT"))));
        mockMvc.perform(get("/api/stocks").param("status", "OUT", "SHORTAGE"))
                .andExpect(jsonPath("$.data.totalCount").value(159));
        mockMvc.perform(get("/api/stocks").param("status", "out,excess"))
                .andExpect(jsonPath("$.data.totalCount").value(78));
    }

    @Test
    void 비활성_창고는_기본에서_빠지고_직접_고르면_보인다() throws Exception {
        jdbcTemplate.update("UPDATE warehouse SET active = false WHERE code = 'WH-BR-002'");
        mockMvc.perform(get("/api/stocks")).andExpect(jsonPath("$.data.totalCount").value(792));
        mockMvc.perform(get("/api/stocks").param("warehouseCodes", "WH-BR-002"))
                .andExpect(jsonPath("$.data.totalCount").value(9));
    }

    @Test
    void 정렬() throws Exception {
        mockMvc.perform(get("/api/stocks").param("sort", "currentQuantity").param("direction", "desc"))
                .andExpect(jsonPath("$.data.items[0].sku").value("OIL-FLT-001"))
                .andExpect(jsonPath("$.data.items[0].currentQuantity").value(432));
        mockMvc.perform(get("/api/stocks").param("sort", "status"))   // 없음 → 부족 → 정상 → 과잉, 같으면 SKU·창고
                .andExpect(jsonPath("$.data.items[0].status").value("OUT"))
                .andExpect(jsonPath("$.data.items[0].sku").value("AIR-FLT-002"))
                .andExpect(jsonPath("$.data.items[0].warehouseCode").value("WH-BR-011"));
        mockMvc.perform(get("/api/stocks").param("sort", "status").param("direction", "desc"))
                .andExpect(jsonPath("$.data.items[0].status").value("EXCESS"));
        mockMvc.perform(get("/api/stocks").param("sort", "safetyRatio").param("direction", "desc"))   // 현재고 ÷ 적용 안전재고
                .andExpect(jsonPath("$.data.items[0].sku").value("OIL-FLT-001"))
                .andExpect(jsonPath("$.data.items[0].warehouseCode").value("WH-HQ-005"));
    }

    @Test
    void 안전재고_대비_정렬에서_안전재고_0인_행은_방향과_무관하게_맨_뒤() throws Exception {
        jdbcTemplate.update("""
                UPDATE stock SET safety_stock = 0
                WHERE sku = 'AIR-FLT-002' AND warehouse_id = (SELECT id FROM warehouse WHERE code = 'WH-BR-011')""");
        for (String direction : new String[]{"asc", "desc"}) {
            mockMvc.perform(get("/api/stocks").param("sort", "safetyRatio").param("direction", direction)
                            .param("size", "50").param("page", "17"))   // 801행의 마지막 페이지(801 = 50 × 16 + 1)
                    .andExpect(jsonPath("$.data.items", hasSize(1)))
                    .andExpect(jsonPath("$.data.items[0].sku").value("AIR-FLT-002"))
                    .andExpect(jsonPath("$.data.items[0].safetyStock").value(0));
        }
    }

    @Test
    void 최근_조정일_정렬은_조정한_적_없는_행을_맨_뒤로() throws Exception {
        jdbcTemplate.update("""
                UPDATE stock SET last_adjusted_at = TIMESTAMPTZ '2026-12-14 09:30:00+09:00'
                WHERE sku = 'WSH-FLU-2L' AND warehouse_id = (SELECT id FROM warehouse WHERE code = 'WH-BR-001')""");
        for (String direction : new String[]{"asc", "desc"}) {
            mockMvc.perform(get("/api/stocks").param("sort", "lastAdjustedAt").param("direction", direction))
                    .andExpect(jsonPath("$.data.items[0].sku").value("WSH-FLU-2L"))
                    .andExpect(jsonPath("$.data.items[0].lastAdjustedAt").value("2026-12-14T09:30:00+09:00"))
                    .andExpect(jsonPath("$.data.items[1].lastAdjustedAt").value(org.hamcrest.Matchers.nullValue()));
        }
    }

    @Test
    void 아주_긴_상태_필터도_500_없이_처리한다() throws Exception {
        // 예전 정규식은 OUT를 1,536번 이어 붙인 값에서 스택이 넘쳤다(PR #25 리뷰). possessive 반복으로 바꿈
        String manyOuts = String.join(",", Collections.nCopies(1536, "OUT"));
        mockMvc.perform(get("/api/stocks").param("status", manyOuts))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCount").value(49));
        mockMvc.perform(get("/api/stocks").param("status", manyOuts + ",LOW"))   // 마지막 값이 틀리면 400
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.status").exists());
    }

    @Test
    void 아주_큰_수량도_상태를_계산한다() throws Exception {
        // 안전재고 × 3이 int 범위를 넘어도 넘치지 않게 bigint로 곱한다(PR #25 리뷰)
        jdbcTemplate.update("""
                UPDATE stock SET current_qty = 1000000000, safety_stock = 1000000000
                WHERE sku = 'BRK-PAD-FR-001' AND warehouse_id = (SELECT id FROM warehouse WHERE code = 'WH-HQ-001')""");
        mockMvc.perform(get("/api/stocks").param("keyword", "BRK-PAD-FR-001").param("warehouseCodes", "WH-HQ-001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].status").value("NORMAL"));
        mockMvc.perform(get("/api/stocks/summary")).andExpect(status().isOk());
    }

    @Test
    void 범위_밖_페이지는_빈_목록과_건수() throws Exception {
        mockMvc.perform(get("/api/stocks").param("page", "999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", hasSize(0)))
                .andExpect(jsonPath("$.data.totalCount").value(801));
    }

    @Test
    void 허용하지_않은_조건은_400_VALIDATION_ERROR() throws Exception {
        mockMvc.perform(get("/api/stocks").param("sort", "price"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.sort").exists());
        mockMvc.perform(get("/api/stocks").param("status", "LOW"))
                .andExpect(jsonPath("$.error.details.status").exists());
        mockMvc.perform(get("/api/stocks").param("size", "30"))
                .andExpect(jsonPath("$.error.details.size").exists());
        mockMvc.perform(get("/api/stocks").param("page", "0"))
                .andExpect(jsonPath("$.error.details.page").exists());
        mockMvc.perform(get("/api/stocks").param("keyword", "가".repeat(51)))
                .andExpect(jsonPath("$.error.details.keyword").exists());
    }

    // ===== ST-API-02 상단 지표 =====

    @Test
    void 상단_지표는_고유_SKU와_부족_없음_행_수() throws Exception {
        mockMvc.perform(get("/api/stocks/summary").param("keyword", "브레이크"))   // 검색·필터와 무관
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalSkuCount").value(40))
                .andExpect(jsonPath("$.data.shortageCount").value(110))
                .andExpect(jsonPath("$.data.outOfStockCount").value(49))
                .andExpect(jsonPath("$.data.recentAdjustmentCount").value(0));   // 시드 초기 재고는 조정 기록이 아님
    }

    @Test
    void 최근_7일_조정만_센다() throws Exception {
        insertAdjustment("ADJ-2026-0001", "now()");
        insertAdjustment("ADJ-2026-0002", "now() - INTERVAL '8 days'");
        mockMvc.perform(get("/api/stocks/summary"))
                .andExpect(jsonPath("$.data.recentAdjustmentCount").value(1));
    }

    // ===== 창고 수정 이름 칸 정규식 (Item PR #18 리뷰와 같은 수정) =====

    @Test
    void 창고_수정의_줄바꿈이_섞인_아주_긴_이름도_바로_400() throws Exception {
        String longName = "a".repeat(64_000) + "\\nB";
        assertTimeout(Duration.ofSeconds(2), () ->
                mockMvc.perform(patch("/api/warehouses/{code}", "WH-BR-001").contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\": \"" + longName + "\", \"version\": 0}"))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error.details.name").exists()));
        mockMvc.perform(patch("/api/warehouses/{code}", "WH-BR-001").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \" \\n\\t \", \"version\": 0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.name").exists());
        mockMvc.perform(patch("/api/warehouses/{code}", "WH-BR-001").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \"서울\\n강남지점\", \"version\": 0}"))   // 줄바꿈이 섞여도 글자가 있으면 통과
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name", not(is(""))));
    }

    private void insertAdjustment(String adjustmentNo, String createdAt) {
        jdbcTemplate.update("""
                INSERT INTO stock_adjustment (adjustment_no, warehouse_id, sku, adjust_type, requested_qty, before_qty, after_qty,
                                              reason, actor_employee_no, actor_name, created_at)
                SELECT ?, id, 'BRK-PAD-FR-001', 'INCREASE', 1, 18, 19, 'RETURNED', 'HQ002', '박철수', %s
                FROM warehouse WHERE code = 'WH-HQ-001'""".formatted(createdAt), adjustmentNo);
    }
}
