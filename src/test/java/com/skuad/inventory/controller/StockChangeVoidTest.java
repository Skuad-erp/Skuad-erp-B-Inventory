package com.skuad.inventory.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skuad.inventory.TestcontainersConfiguration;
import com.skuad.inventory.client.ItemClient;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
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
import org.springframework.transaction.annotation.Transactional;

/**
 * IV-API-08 재고 변경 반영 막기 (DEC-111·DEC-116). 클래스 전체 @Transactional(롤백).
 * InternalStockChangeControllerTest와 같은 컨텍스트를 쓰도록 ItemClient를 똑같이 가짜로 둔다(사본에 있는 SKU만 써서 부르지 않음)
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class StockChangeVoidTest {

    static final String SHIP = """
            {"changeType": "SO_SHIP", "orderNo": "%s", "warehouseCode": "WH-HQ-001", "destinationWarehouseCode": "WH-BR-001",
             "businessDate": "2026-12-15", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
             "lines": [{"lineNo": 1, "sku": "ENG-OIL-5W30-1L", "quantity": 5}]}""";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @PersistenceContext
    EntityManager entityManager;

    @MockitoBean
    ItemClient itemClient;

    @Test
    void 반영_안_된_키를_막으면_VOIDED이고_늦게_온_재고_변경은_409로_반영하지_않는다() throws Exception {
        voidChange("SO-2026-0700", "SO_SHIP")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("VOIDED"))
                .andExpect(jsonPath("$.data.result").value(nullValue()));

        change(SHIP.formatted("SO-2026-0700"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("STOCK_CHANGE_VOIDED"))
                .andExpect(jsonPath("$.error.details.orderNo").value("SO-2026-0700"))
                .andExpect(jsonPath("$.error.details.changeType").value("SO_SHIP"))
                .andExpect(jsonPath("$.error.details.voidedAt").exists());
        entityManager.flush();

        assertThat(stock("WH-HQ-001", "ENG-OIL-5W30-1L")).isEqualTo(245);
        assertThat(count("SELECT count(*) FROM stock_change WHERE order_no = 'SO-2026-0700'")).isZero();
        assertThat(count("SELECT count(*) FROM stock_movement WHERE source_no = 'SO-2026-0700'")).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT caller_service FROM stock_change_void WHERE order_no = 'SO-2026-0700'",
                String.class)).isEqualTo("sales");   // dev(토큰 없음)는 처리 종류의 호출자로 기록
    }

    @Test
    void 막은_키는_결과_조회에서_VOIDED이고_다시_막아도_VOIDED() throws Exception {
        voidChange(" so-2026-0701 ", "SO_SHIP").andExpect(jsonPath("$.data.status").value("VOIDED"));

        result("SO-2026-0701", "SO_SHIP").andExpect(jsonPath("$.data.status").value("VOIDED"));
        voidChange("SO-2026-0701", "SO_SHIP")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("VOIDED"));
        assertThat(count("SELECT count(*) FROM stock_change_void WHERE order_no = 'SO-2026-0701'")).isEqualTo(1);
    }

    @Test
    void 막기는_그_처리_종류만_막는다() throws Exception {
        voidChange("SO-2026-0702", "SO_ARRIVE").andExpect(jsonPath("$.data.status").value("VOIDED"));

        change(SHIP.formatted("SO-2026-0702")).andExpect(status().isOk());   // 같은 주문의 출고는 그대로 반영
        result("SO-2026-0702", "SO_SHIP").andExpect(jsonPath("$.data.status").value("APPLIED"));
        result("SO-2026-0702", "SO_ARRIVE").andExpect(jsonPath("$.data.status").value("VOIDED"));
    }

    @Test
    void 이미_반영된_키를_막으려_하면_막지_않고_APPLIED와_처음_결과를_돌려준다() throws Exception {
        change(SHIP.formatted("SO-2026-0703")).andExpect(status().isOk());

        voidChange("SO-2026-0703", "SO_SHIP")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPLIED"))
                .andExpect(jsonPath("$.data.result.orderNo").value("SO-2026-0703"))
                .andExpect(jsonPath("$.data.result.lines[0].quantityAfter").value(240));

        assertThat(count("SELECT count(*) FROM stock_change_void WHERE order_no = 'SO-2026-0703'")).isZero();
        change(SHIP.formatted("SO-2026-0703"))   // 같은 요청 재전송은 계속 처음 결과
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.replayed").value(true));
    }

    @Test
    void 처리_종류나_주문번호가_틀리면_400이고_막지_않는다() throws Exception {
        voidChange("SO-2026-0704", "SO_SHIPPED")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.changeType").exists());
        voidChange("SO-2026-0704", "PO_RECEIVE")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.orderNo").exists());
        voidChange("SO_2026_0704", "SO_SHIP")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.orderNo").exists());
        assertThat(count("SELECT count(*) FROM stock_change_void")).isZero();
    }

    private ResultActions voidChange(String orderNo, String changeType) throws Exception {
        return mockMvc.perform(post("/internal/inventory/stock-changes/{orderNo}/{changeType}/void", orderNo, changeType));
    }

    private ResultActions result(String orderNo, String changeType) throws Exception {
        return mockMvc.perform(get("/internal/inventory/stock-changes/{orderNo}/{changeType}", orderNo, changeType));
    }

    private ResultActions change(String json) throws Exception {
        return mockMvc.perform(post("/internal/inventory/stock-changes").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private int stock(String warehouseCode, String sku) {
        Integer value = jdbcTemplate.queryForObject("""
                SELECT s.current_qty FROM stock s JOIN warehouse w ON w.id = s.warehouse_id
                WHERE w.code = ? AND s.sku = ?""", Integer.class, warehouseCode, sku);
        return value == null ? 0 : value;
    }

    private int count(String sql) {
        Integer value = jdbcTemplate.queryForObject(sql, Integer.class);
        return value == null ? 0 : value;
    }
}
