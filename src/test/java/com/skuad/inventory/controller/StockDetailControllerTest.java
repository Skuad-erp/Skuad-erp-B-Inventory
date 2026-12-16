package com.skuad.inventory.controller;

import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/**
 * ST-API-03 부품별 재고 상세 · 04 단건 재고 · 05 창고별 안전재고 수정 (FR-ST-04·05·06, DEC-94·110).
 * dev 시드: BRK-PAD-FR-001은 46개 창고에 재고 행(서울 창고 18개·안전재고 25), 행마다 초기 원장 1건(ADJUST, 시스템).
 * 재고 행이 하나도 없는 부품: ENG-OIL-15W40-4L·WPR-BLD-22. 테스트마다 롤백. 지점 범위·권한은 SecurityConfigTest
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class StockDetailControllerTest {

    private static final String SKU = "BRK-PAD-FR-001";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    // ===== ST-API-03 부품별 재고 상세 =====

    @Test
    void 상세는_부품_정보와_창고별_재고와_최근_이동_5건() throws Exception {
        mockMvc.perform(get("/api/stocks/items/{sku}", "brk-pad-fr-001"))   // SKU 정규화
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sku").value(SKU))
                .andExpect(jsonPath("$.data.itemName").value("브레이크 패드 (전륜)"))
                .andExpect(jsonPath("$.data.category").value("제동"))
                .andExpect(jsonPath("$.data.unit").value("SET"))
                .andExpect(jsonPath("$.data.itemActive").value(true))
                .andExpect(jsonPath("$.data.warehouses", hasSize(46)))
                // 현재고 많은 순 → 창고 코드
                .andExpect(jsonPath("$.data.warehouses[0].warehouseCode").value("WH-BR-057"))
                .andExpect(jsonPath("$.data.warehouses[0].currentQuantity").value(29))
                .andExpect(jsonPath("$.data.warehouses[1].warehouseCode").value("WH-BR-079"))
                .andExpect(jsonPath("$.data.warehouses[0].safetyStockSource").value("WAREHOUSE"))
                .andExpect(jsonPath("$.data.warehouses[0].status").exists())
                .andExpect(jsonPath("$.data.recentMovements", hasSize(5)))
                .andExpect(jsonPath("$.data.recentMovements[*].type", everyItem(is("ADJUST"))))   // 시드 초기 재고
                .andExpect(jsonPath("$.data.recentMovements[0].actorName").value("시스템"));
    }

    @Test
    void 최근_이동은_최신순이다() throws Exception {
        stockChange("""
                {"changeType": "PO_RECEIVE", "orderNo": "PO-2026-0960", "warehouseCode": "WH-HQ-001",
                 "businessDate": "2026-12-16", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "BRK-PAD-FR-001", "quantity": 5}]}
                """);
        mockMvc.perform(get("/api/stocks/items/{sku}", SKU))
                .andExpect(jsonPath("$.data.recentMovements[0].type").value("INBOUND"))
                .andExpect(jsonPath("$.data.recentMovements[0].quantity").value(5))
                .andExpect(jsonPath("$.data.recentMovements[0].actorName").value("박철수"))
                .andExpect(jsonPath("$.data.recentMovements[0].warehouseCode").value("WH-HQ-001"))
                .andExpect(jsonPath("$.data.recentMovements[0].warehouseName").value("서울 창고"));
    }

    @Test
    void 비활성_창고는_상세에서_빠진다() throws Exception {
        jdbcTemplate.update("UPDATE warehouse SET active = false WHERE code = 'WH-BR-057'");
        mockMvc.perform(get("/api/stocks/items/{sku}", SKU))
                .andExpect(jsonPath("$.data.warehouses", hasSize(45)))
                .andExpect(jsonPath("$.data.warehouses[0].warehouseCode").value("WH-BR-079"));
    }

    @Test
    void 재고_행이_없는_부품은_빈_목록이고_없는_부품은_404() throws Exception {
        mockMvc.perform(get("/api/stocks/items/{sku}", "WPR-BLD-22"))   // 본사(dev)는 행이 없어도 부품 정보와 빈 목록
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.itemActive").value(false))
                .andExpect(jsonPath("$.data.warehouses", hasSize(0)))
                .andExpect(jsonPath("$.data.recentMovements", hasSize(0)));
        mockMvc.perform(get("/api/stocks/items/{sku}", "NO-SUCH-SKU"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("STOCK_NOT_FOUND"));
    }

    // ===== ST-API-04 단건 재고 =====

    @Test
    void 단건은_현재고_적용_안전재고_출처_version() throws Exception {
        mockMvc.perform(get("/api/stocks/{code}/{sku}", "wh-hq-001", "brk-pad-fr-001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentQuantity").value(18))
                .andExpect(jsonPath("$.data.safetyStock").value(25))
                .andExpect(jsonPath("$.data.safetyStockSource").value("WAREHOUSE"))
                .andExpect(jsonPath("$.data.version").value(0));
    }

    @Test
    void 재고_행이_없으면_0과_부품_기본값과_version_null() throws Exception {
        mockMvc.perform(get("/api/stocks/{code}/{sku}", "WH-BR-001", "ENG-OIL-0W20-4L"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentQuantity").value(0))
                .andExpect(jsonPath("$.data.safetyStock").value(20))
                .andExpect(jsonPath("$.data.safetyStockSource").value("ITEM_DEFAULT"))
                .andExpect(jsonPath("$.data.version").value(nullValue()));
    }

    @Test
    void 단건은_없는_창고면_WAREHOUSE_NOT_FOUND_없는_부품이면_ITEM_NOT_FOUND() throws Exception {
        mockMvc.perform(get("/api/stocks/{code}/{sku}", "WH-BR-999", SKU))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_NOT_FOUND"));
        mockMvc.perform(get("/api/stocks/{code}/{sku}", "WH-HQ-001", "NO-SUCH-SKU"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("ITEM_NOT_FOUND"));
    }

    // ===== ST-API-05 창고별 안전재고 수정 =====

    @Test
    void 안전재고를_바꾸면_상태가_다시_계산되고_version과_이력은_그대로() throws Exception {
        int movementsBefore = movementCount();
        updateSafetyStock("WH-HQ-001", "{\"safetyStock\": 10}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.warehouseCode").value("WH-HQ-001"))
                .andExpect(jsonPath("$.data.safetyStock").value(10))
                .andExpect(jsonPath("$.data.safetyStockSource").value("WAREHOUSE"))
                .andExpect(jsonPath("$.data.status").value("NORMAL"));   // 18 ≥ 10 (바꾸기 전 25면 부족)
        mockMvc.perform(get("/api/stocks/{code}/{sku}", "WH-HQ-001", SKU))
                .andExpect(jsonPath("$.data.version").value(0));   // DEC-110: 수량이 아니라 version을 올리지 않음
        assertThat(movementCount()).isEqualTo(movementsBefore);   // 이동 이력 없음(FR-ST-06)
    }

    @Test
    void null을_보내면_창고별_값을_지우고_부품_기본값() throws Exception {
        updateSafetyStock("WH-HQ-001", "{\"safetyStock\": null}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.safetyStock").value(25))   // 부품 기본 안전재고
                .andExpect(jsonPath("$.data.safetyStockSource").value("ITEM_DEFAULT"));
    }

    @Test
    void 안전재고_수정의_잘못된_요청() throws Exception {
        updateSafetyStock("WH-HQ-001", "{}")   // 칸이 빠지면 지우기와 구분할 수 없어 400
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REQUEST_INVALID_FORMAT"));
        updateSafetyStock("WH-HQ-001", "{\"safetyStock\": -1}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.safetyStock").exists());
        mockMvc.perform(patch("/api/stocks/{code}/{sku}/safety-stock", "WH-BR-001", "ENG-OIL-0W20-4L")   // 재고 행 없음
                        .contentType(MediaType.APPLICATION_JSON).content("{\"safetyStock\": 5}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("STOCK_NOT_FOUND"));
        updateSafetyStock("WH-BR-999", "{\"safetyStock\": 5}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_NOT_FOUND"));
    }

    private ResultActions updateSafetyStock(String warehouseCode, String body) throws Exception {
        return mockMvc.perform(patch("/api/stocks/{code}/{sku}/safety-stock", warehouseCode, SKU)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void stockChange(String body) throws Exception {
        mockMvc.perform(post("/internal/inventory/stock-changes").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
    }

    private int movementCount() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM stock_movement", Integer.class);
    }
}
