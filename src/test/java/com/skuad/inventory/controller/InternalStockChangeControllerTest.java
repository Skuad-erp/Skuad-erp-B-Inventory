package com.skuad.inventory.controller;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.assertj.core.api.Assertions.assertThat;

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
 * IV-API-01 재고 변경 v0: 07 게시본·검수 시나리오(AC-01~05) 기준.
 * 클래스 전체 @Transactional: 서비스 트랜잭션이 테스트 트랜잭션에 합류해 테스트가 끝나면 재고·원장 변경이 모두 롤백된다
 * (다른 테스트가 보는 시드 재고·원장 건수를 지키기 위함).
 * 커밋하지 않으니 JPA가 모아 둔 UPDATE가 DB에 아직 안 갔을 수 있다 → SQL로 확인하기 전에 flush 한다.
 * 사본에 없는 SKU는 Item 원본에서 채우므로(DEC-113) ItemClient를 가짜로 둔다: 따로 정하지 않으면 "Item에도 없음"(빈 목록)
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class InternalStockChangeControllerTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @PersistenceContext
    EntityManager entityManager;

    @MockitoBean
    ItemClient itemClient;

    @Test
    void PO_입고는_본사_창고_재고를_더하고_라인마다_INBOUND_원장을_남긴다() throws Exception {
        // AC-01: 서울 창고 릴레이 0 → 100, 점화코일 28 → 48
        change("""
                {"changeType": "PO_RECEIVE", "orderNo": "PO-2026-0004", "warehouseCode": "WH-HQ-001",
                 "businessDate": "2026-12-15", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "RLY-12V-30A-01", "quantity": 100},
                           {"lineNo": 2, "sku": "IGN-COIL-V6-01", "quantity": 20}]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changeType").value("PO_RECEIVE"))
                .andExpect(jsonPath("$.data.orderNo").value("PO-2026-0004"))
                .andExpect(jsonPath("$.data.destinationWarehouseCode").value(nullValue()))
                .andExpect(jsonPath("$.data.businessDate").value("2026-12-15"))
                .andExpect(jsonPath("$.data.replayed").value(false))
                .andExpect(jsonPath("$.data.lines[0].sku").value("RLY-12V-30A-01"))
                .andExpect(jsonPath("$.data.lines[0].quantityAfter").value(100))
                .andExpect(jsonPath("$.data.lines[1].quantityAfter").value(48));

        assertThat(stock("WH-HQ-001", "RLY-12V-30A-01")).isEqualTo(100);
        assertThat(stock("WH-HQ-001", "IGN-COIL-V6-01")).isEqualTo(48);
        assertThat(count("SELECT count(*) FROM stock_movement WHERE source_no = 'PO-2026-0004' AND movement_type = 'INBOUND'"))
                .isEqualTo(2);
    }

    @Test
    void 같은_요청을_다시_보내면_재고는_그대로이고_처음_결과를_replayed_true로_돌려준다() throws Exception {
        String body = """
                {"changeType": "PO_RECEIVE", "orderNo": "PO-2026-0004", "warehouseCode": "WH-HQ-001",
                 "businessDate": "2026-12-15", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "RLY-12V-30A-01", "quantity": 100}]}""";
        change(body).andExpect(status().isOk());

        change(body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.replayed").value(true))
                .andExpect(jsonPath("$.data.lines[0].quantityAfter").value(100));

        assertThat(stock("WH-HQ-001", "RLY-12V-30A-01")).isEqualTo(100);
        assertThat(count("SELECT count(*) FROM stock_movement WHERE source_no = 'PO-2026-0004'")).isEqualTo(1);
    }

    @Test
    void 같은_키에_다른_내용이면_422이고_재고는_처음_요청대로다() throws Exception {
        change("""
                {"changeType": "PO_RECEIVE", "orderNo": "PO-2026-0007", "warehouseCode": "WH-HQ-001",
                 "businessDate": "2026-12-15", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "RLY-12V-30A-01", "quantity": 10}]}""")
                .andExpect(status().isOk());

        change("""
                {"changeType": "PO_RECEIVE", "orderNo": "PO-2026-0007", "warehouseCode": "WH-HQ-001",
                 "businessDate": "2026-12-15", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "RLY-12V-30A-01", "quantity": 11}]}""")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.code").value("STOCK_CHANGE_KEY_MISMATCH"))
                .andExpect(jsonPath("$.error.details.original.lineCount").value(1))
                .andExpect(jsonPath("$.error.details.original.businessDate").value("2026-12-15"));

        assertThat(stock("WH-HQ-001", "RLY-12V-30A-01")).isEqualTo(10);
    }

    @Test
    void SO_출고는_본사에서_빼고_도착은_지점에_더한다() throws Exception {
        // AC-02: 서울 엔진오일 245 → 215, 강남 0 → 30. 같은 주문번호라도 처리 종류가 달라 각각 반영된다
        change("""
                {"changeType": "SO_SHIP", "orderNo": "SO-2026-0004", "warehouseCode": "WH-HQ-001",
                 "destinationWarehouseCode": "WH-BR-001", "businessDate": "2026-12-15",
                 "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "ENG-OIL-5W30-1L", "quantity": 30}]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.destinationWarehouseCode").value("WH-BR-001"))
                .andExpect(jsonPath("$.data.lines[0].quantityAfter").value(215));

        change("""
                {"changeType": "SO_ARRIVE", "orderNo": "SO-2026-0004", "warehouseCode": "WH-BR-001",
                 "businessDate": "2026-12-16", "actor": {"employeeNumber": "BR002", "name": "정민수"},
                 "lines": [{"lineNo": 1, "sku": "ENG-OIL-5W30-1L", "quantity": 30}]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lines[0].quantityAfter").value(30));

        assertThat(stock("WH-HQ-001", "ENG-OIL-5W30-1L")).isEqualTo(215);
        assertThat(stock("WH-BR-001", "ENG-OIL-5W30-1L")).isEqualTo(30);
        assertThat(count("SELECT count(*) FROM stock_movement WHERE source_no = 'SO-2026-0004' AND delta = -30 AND movement_type = 'OUTBOUND'"))
                .isEqualTo(1);
    }

    @Test
    void 도착으로_재고_행이_없으면_새로_만들고_안전재고는_부품_기본값을_쓴다() throws Exception {
        // AC-04: 상무 지점에 배터리 행이 없다 → 6으로 생성, 워셔액 28 → 48
        change("""
                {"changeType": "SO_ARRIVE", "orderNo": "SO-2026-0006", "warehouseCode": "WH-BR-053",
                 "businessDate": "2026-12-16", "actor": {"employeeNumber": "BR005", "name": "윤서연"},
                 "lines": [{"lineNo": 1, "sku": "BAT-12V-60", "quantity": 6},
                           {"lineNo": 2, "sku": "WSH-FLU-2L", "quantity": 20}]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lines[0].quantityAfter").value(6))
                .andExpect(jsonPath("$.data.lines[1].quantityAfter").value(48));

        assertThat(stock("WH-BR-053", "BAT-12V-60")).isEqualTo(6);
        entityManager.flush();
        assertThat(jdbcTemplate.queryForObject("""
                SELECT s.safety_stock FROM stock s JOIN warehouse w ON w.id = s.warehouse_id
                WHERE w.code = 'WH-BR-053' AND s.sku = 'BAT-12V-60'""", Integer.class)).isNull();
    }

    @Test
    void 도착_수량이_0인_라인은_재고와_원장을_바꾸지_않고_성공한다() throws Exception {
        // AC-05: 전량 미수령도 성공으로 기록, quantityAfter는 null
        change("""
                {"changeType": "SO_ARRIVE", "orderNo": "SO-2026-0003", "warehouseCode": "WH-BR-001",
                 "businessDate": "2026-12-16", "actor": {"employeeNumber": "BR002", "name": "정민수"},
                 "lines": [{"lineNo": 1, "sku": "ENG-OIL-5W30-1L", "quantity": 0}]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lines[0].quantity").value(0))
                .andExpect(jsonPath("$.data.lines[0].quantityAfter").value(nullValue()));

        assertThat(stock("WH-BR-001", "ENG-OIL-5W30-1L")).isZero();
        assertThat(count("SELECT count(*) FROM stock_movement WHERE source_no = 'SO-2026-0003'")).isZero();
        assertThat(count("SELECT count(*) FROM stock_change WHERE order_no = 'SO-2026-0003'")).isEqualTo(1);
    }

    @Test
    void 출고는_한_라인이라도_부족하면_409로_전체_거부하고_재고를_바꾸지_않는다() throws Exception {
        // AC-03: 부산 브레이크 패드 4개에 10개 출고 → 같은 요청의 오일필터도 차감되지 않음
        change("""
                {"changeType": "SO_SHIP", "orderNo": "SO-2026-0005", "warehouseCode": "WH-HQ-002",
                 "destinationWarehouseCode": "WH-BR-038", "businessDate": "2026-12-15",
                 "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "BRK-PAD-FR-001", "quantity": 10},
                           {"lineNo": 2, "sku": "OIL-FLT-001", "quantity": 5}]}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("STOCK_INSUFFICIENT"))
                .andExpect(jsonPath("$.error.details.lines.length()").value(1))
                .andExpect(jsonPath("$.error.details.lines[0].lineNo").value(1))
                .andExpect(jsonPath("$.error.details.lines[0].sku").value("BRK-PAD-FR-001"))
                .andExpect(jsonPath("$.error.details.lines[0].requestedQuantity").value(10))
                .andExpect(jsonPath("$.error.details.lines[0].currentQuantity").value(4));

        assertThat(stock("WH-HQ-002", "BRK-PAD-FR-001")).isEqualTo(4);
        assertThat(stock("WH-HQ-002", "OIL-FLT-001")).isEqualTo(259);
    }

    @Test
    void 창고_유형이_맞지_않거나_비활성이거나_없으면_거부한다() throws Exception {
        // PO 입고에 지점 창고
        change("""
                {"changeType": "PO_RECEIVE", "orderNo": "PO-2026-0009", "warehouseCode": "WH-BR-001",
                 "businessDate": "2026-12-15", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "RLY-12V-30A-01", "quantity": 1}]}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_TYPE_MISMATCH"))
                .andExpect(jsonPath("$.error.details.expectedType").value("HQ"));
        // 비활성 수령 지점(AC-07)
        change("""
                {"changeType": "SO_SHIP", "orderNo": "SO-2026-0009", "warehouseCode": "WH-HQ-001",
                 "destinationWarehouseCode": "WH-BR-016", "businessDate": "2026-12-15",
                 "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "ENG-OIL-5W30-1L", "quantity": 1}]}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_INACTIVE"))
                .andExpect(jsonPath("$.error.details.warehouseCode").value("WH-BR-016"));
        assertThat(stock("WH-HQ-001", "ENG-OIL-5W30-1L")).isEqualTo(245);
        // 없는 창고
        change("""
                {"changeType": "PO_RECEIVE", "orderNo": "PO-2026-0010", "warehouseCode": "WH-HQ-999",
                 "businessDate": "2026-12-15", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "RLY-12V-30A-01", "quantity": 1}]}""")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_NOT_FOUND"));
    }

    @Test
    void 사본에도_Item에도_없는_SKU는_404_ITEM_NOT_FOUND() throws Exception {
        change("""
                {"changeType": "PO_RECEIVE", "orderNo": "PO-2026-0011", "warehouseCode": "WH-HQ-001",
                 "businessDate": "2026-12-15", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "NO-SUCH-SKU", "quantity": 1}]}""")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("ITEM_NOT_FOUND"))
                .andExpect(jsonPath("$.error.details.skus[0]").value("NO-SUCH-SKU"));
    }

    @Test
    void 처리_종류에_맞지_않는_요청은_400_VALIDATION_ERROR() throws Exception {
        // 주문번호 접두어
        change("""
                {"changeType": "PO_RECEIVE", "orderNo": "SO-2026-0001", "warehouseCode": "WH-HQ-001",
                 "businessDate": "2026-12-15", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "RLY-12V-30A-01", "quantity": 1}]}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.orderNo").exists());
        // 주문번호에 '/' 같은 글자: 결과 조회 경로로 찾을 수 없으므로 처음부터 거부
        change("""
                {"changeType": "PO_RECEIVE", "orderNo": "PO-2026/A", "warehouseCode": "WH-HQ-001",
                 "businessDate": "2026-12-15", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "RLY-12V-30A-01", "quantity": 1}]}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.orderNo").value("영문 대문자·숫자·하이픈 1~40자여야 합니다."));
        // 출고에 수령 지점 없음 + 수량 0
        change("""
                {"changeType": "SO_SHIP", "orderNo": "SO-2026-0001", "warehouseCode": "WH-HQ-001",
                 "businessDate": "2026-12-15", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "ENG-OIL-5W30-1L", "quantity": 0}]}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.destinationWarehouseCode").exists())
                .andExpect(jsonPath("$.error.details.lines").exists());
        // 같은 SKU 두 줄
        change("""
                {"changeType": "PO_RECEIVE", "orderNo": "PO-2026-0001", "warehouseCode": "WH-HQ-001",
                 "businessDate": "2026-12-15", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "RLY-12V-30A-01", "quantity": 1},
                           {"lineNo": 2, "sku": "rly-12v-30a-01", "quantity": 1}]}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.lines").exists());
        // 없는 처리 종류
        change("""
                {"changeType": "TRANSFER", "orderNo": "PO-2026-0001", "warehouseCode": "WH-HQ-001",
                 "businessDate": "2026-12-15", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "RLY-12V-30A-01", "quantity": 1}]}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.changeType").exists());
    }

    @Test
    void null인_라인은_400_VALIDATION_ERROR() throws Exception {
        change("""
                {"changeType": "PO_RECEIVE", "orderNo": "PO-2026-0004", "warehouseCode": "WH-HQ-001",
                 "businessDate": "2026-12-15", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [null]}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details['lines[0]']").exists());
    }

    @Test
    void 더한_현재고가_최대치를_넘으면_400이고_앞_라인도_반영하지_않는다() throws Exception {
        // 릴레이 0 + 100은 정상, 점화코일 28 + 2147483647은 int 범위 초과 → 주문 전체 거부
        change("""
                {"changeType": "PO_RECEIVE", "orderNo": "PO-2026-0004", "warehouseCode": "WH-HQ-001",
                 "businessDate": "2026-12-15", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "RLY-12V-30A-01", "quantity": 100},
                           {"lineNo": 2, "sku": "IGN-COIL-V6-01", "quantity": 2147483647}]}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.lines").exists());
    }

    @Test
    void 여러_번_바꿔도_원장_합계는_현재고와_같다() throws Exception {
        change("""
                {"changeType": "PO_RECEIVE", "orderNo": "PO-2026-0004", "warehouseCode": "WH-HQ-001",
                 "businessDate": "2026-12-15", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "RLY-12V-30A-01", "quantity": 100}]}""")
                .andExpect(status().isOk());
        change("""
                {"changeType": "SO_SHIP", "orderNo": "SO-2026-0004", "warehouseCode": "WH-HQ-001",
                 "destinationWarehouseCode": "WH-BR-001", "businessDate": "2026-12-15",
                 "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "RLY-12V-30A-01", "quantity": 40}]}""")
                .andExpect(status().isOk());
        change("""
                {"changeType": "SO_ARRIVE", "orderNo": "SO-2026-0004", "warehouseCode": "WH-BR-001",
                 "businessDate": "2026-12-16", "actor": {"employeeNumber": "BR002", "name": "정민수"},
                 "lines": [{"lineNo": 1, "sku": "RLY-12V-30A-01", "quantity": 40}]}""")
                .andExpect(status().isOk());

        // FR-MV-02: 모든 재고 행에서 원장 합계 = 현재고
        assertThat(count("""
                SELECT count(*) FROM stock s
                WHERE s.current_qty <> COALESCE((SELECT sum(m.delta) FROM stock_movement m
                                                 WHERE m.warehouse_id = s.warehouse_id AND m.sku = s.sku), 0)""")).isZero();
    }

    // ===== IV-API-02 결과 조회 =====

    @Test
    void 반영된_주문은_APPLIED와_처음_결과를_돌려준다() throws Exception {
        change("""
                {"changeType": "PO_RECEIVE", "orderNo": "PO-2026-0004", "warehouseCode": "WH-HQ-001",
                 "businessDate": "2026-12-15", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                 "lines": [{"lineNo": 1, "sku": "RLY-12V-30A-01", "quantity": 100},
                           {"lineNo": 2, "sku": "IGN-COIL-V6-01", "quantity": 20}]}""")
                .andExpect(status().isOk());

        result(" po-2026-0004 ", "PO_RECEIVE")   // 주문번호는 앞뒤 공백 제거 + 대문자로 맞춰 찾는다
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPLIED"))
                .andExpect(jsonPath("$.data.result.changeType").value("PO_RECEIVE"))
                .andExpect(jsonPath("$.data.result.orderNo").value("PO-2026-0004"))
                .andExpect(jsonPath("$.data.result.warehouseCode").value("WH-HQ-001"))
                .andExpect(jsonPath("$.data.result.businessDate").value("2026-12-15"))
                .andExpect(jsonPath("$.data.result.processedAt").exists())
                .andExpect(jsonPath("$.data.result.replayed").doesNotExist())
                .andExpect(jsonPath("$.data.result.lines[0].sku").value("RLY-12V-30A-01"))
                .andExpect(jsonPath("$.data.result.lines[0].quantityAfter").value(100))
                .andExpect(jsonPath("$.data.result.lines[1].quantityAfter").value(48));
        // 조회는 재고를 바꾸지 않는다
        assertThat(stock("WH-HQ-001", "RLY-12V-30A-01")).isEqualTo(100);
    }

    @Test
    void 반영_안_된_주문은_404가_아니라_200과_NOT_APPLIED() throws Exception {
        result("PO-2026-0999", "PO_RECEIVE")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("NOT_APPLIED"))
                .andExpect(jsonPath("$.data.result").value(nullValue()));
        // 409로 거부된 주문이 NOT_APPLIED인지는 StockChangeConcurrencyTest에서 본다
        // (이 클래스는 테스트 트랜잭션 안이라 거부된 요청의 키 저장도 롤백되지 않고 남아 보이기 때문)
    }

    @Test
    void 처리_종류가_세_값이_아니면_400_VALIDATION_ERROR() throws Exception {
        result("PO-2026-0004", "TRANSFER")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.changeType").exists());
        result("PO-2026-0004", "po_receive").andExpect(status().isBadRequest());
    }

    private ResultActions result(String orderNo, String changeType) throws Exception {
        return mockMvc.perform(get("/internal/inventory/stock-changes/{orderNo}/{changeType}", orderNo, changeType));
    }

    private ResultActions change(String body) throws Exception {
        return mockMvc.perform(post("/internal/inventory/stock-changes")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private Integer stock(String warehouseCode, String sku) {
        entityManager.flush();
        return jdbcTemplate.queryForObject("""
                SELECT s.current_qty FROM stock s JOIN warehouse w ON w.id = s.warehouse_id
                WHERE w.code = ? AND s.sku = ?""", Integer.class, warehouseCode, sku);
    }

    private Integer count(String sql) {
        entityManager.flush();
        return jdbcTemplate.queryForObject(sql, Integer.class);
    }
}
