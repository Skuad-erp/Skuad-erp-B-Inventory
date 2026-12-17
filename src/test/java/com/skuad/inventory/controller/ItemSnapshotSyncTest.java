package com.skuad.inventory.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import com.skuad.inventory.TestcontainersConfiguration;
import com.skuad.inventory.client.ItemClient;
import com.skuad.inventory.client.ItemClient.ItemData;
import com.skuad.inventory.client.ItemClient.ItemPage;
import com.skuad.inventory.client.ItemClient.ItemUnavailableException;
import com.skuad.inventory.domain.ItemUnit;
import com.skuad.inventory.service.ItemSnapshotStartupSync;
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
 * 부품 사본 맞추기 (FR-IT-11·FR-IF-07, DEC-113). Item 호출은 ItemClient를 가짜로 바꿔서 본다(Item 없이).
 * 1) IV-API-06 반영: 원본 수정 시각이 더 최신일 때만 바뀐다(같으면·오래되면 applied=false, 값 그대로)
 * 2) 원본 보충: 재고 변경 때 사본에 없는 SKU를 IT-API-08로 채운다. Item에도 없으면 404, Item 장애면 503(재고 안 바뀜)
 * 3) 기동 맞춤: IT-API-09 전체 페이지를 돌며 반영. Item 장애여도 예외 없이 끝난다(기동 계속)
 * 클래스 전체 @Transactional: 테스트가 끝나면 사본·재고 변경이 모두 롤백된다(SQL로 재고를 보기 전에 flush)
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class ItemSnapshotSyncTest {

    /** 시드 사본의 원본 수정 시각(InventorySeedRunner) */
    static final OffsetDateTime SEED_TIME = OffsetDateTime.parse("2000-01-01T00:00:00Z");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    ItemSnapshotStartupSync startupSync;

    @PersistenceContext
    EntityManager entityManager;

    @MockitoBean
    ItemClient itemClient;

    // ===== IV-API-06 =====

    @Test
    void 없는_SKU는_새로_만들고_applied_true() throws Exception {
        putSnapshot("NEW-PART-001", body("새 부품", "엔진/오일", "BOX", 7, true, "2026-12-17T10:00:00+09:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sku").value("NEW-PART-001"))
                .andExpect(jsonPath("$.data.applied").value(true));

        Map<String, Object> row = snapshot("NEW-PART-001");
        assertThat(row.get("name")).isEqualTo("새 부품");
        assertThat(row.get("category")).isEqualTo("엔진/오일");
        assertThat(row.get("unit")).isEqualTo("BOX");
        assertThat(row.get("default_safety_stock")).isEqualTo(7);
        assertThat(row.get("active")).isEqualTo(true);
        assertThat(row.get("updated_kst")).isEqualTo("2026-12-17 10:00:00");
    }

    @Test
    void 더_최신이면_바꾸고_같거나_오래되면_그대로_두고_applied_false() throws Exception {
        String sku = "ENG-OIL-5W30-1L";   // 시드: 엔진오일 5W-30 1L, 안전재고 50, 활성
        putSnapshot(sku, body("엔진오일 이름 변경", "엔진/오일", "EA", 60, false, "2026-12-17T10:00:00+09:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.applied").value(true));
        assertThat(snapshot(sku).get("name")).isEqualTo("엔진오일 이름 변경");
        assertThat(snapshot(sku).get("default_safety_stock")).isEqualTo(60);
        assertThat(snapshot(sku).get("active")).isEqualTo(false);

        // 같은 시각: 같은 요청이 다시 와도 결과가 같다(값이 달라도 바꾸지 않는다)
        putSnapshot(sku, body("같은 시각 다른 이름", "엔진/오일", "EA", 70, true, "2026-12-17T01:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.applied").value(false));
        // 더 오래된 시각: 늦게 도착한 옛 요청은 무시
        putSnapshot(sku, body("옛 이름", "엔진/오일", "EA", 80, true, "2026-12-17T09:59:59+09:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.applied").value(false));

        Map<String, Object> row = snapshot(sku);
        assertThat(row.get("name")).isEqualTo("엔진오일 이름 변경");
        assertThat(row.get("default_safety_stock")).isEqualTo(60);
        assertThat(row.get("active")).isEqualTo(false);
    }

    @Test
    void 경로_SKU는_대문자로_맞추고_앞뒤_공백을_뺀_이름으로_저장한다() throws Exception {
        putSnapshot("eng-oil-5w30-1l", body("  엔진오일 새 이름  ", " 엔진/오일 ", "EA", 50, true, "2026-12-17T10:00:00+09:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sku").value("ENG-OIL-5W30-1L"))
                .andExpect(jsonPath("$.data.applied").value(true));
        assertThat(snapshot("ENG-OIL-5W30-1L").get("name")).isEqualTo("엔진오일 새 이름");
        assertThat(snapshot("ENG-OIL-5W30-1L").get("category")).isEqualTo("엔진/오일");
    }

    @Test
    void 값이_빠졌거나_틀리면_400_VALIDATION_ERROR이고_사본은_그대로() throws Exception {
        putSnapshot("ENG-OIL-5W30-1L", "{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.name").exists())
                .andExpect(jsonPath("$.error.details.category").exists())
                .andExpect(jsonPath("$.error.details.unit").exists())
                .andExpect(jsonPath("$.error.details.defaultSafetyStock").exists())
                .andExpect(jsonPath("$.error.details.active").exists())
                .andExpect(jsonPath("$.error.details.sourceUpdatedAt").exists());
        putSnapshot("ENG-OIL-5W30-1L", body("   ", "엔진/오일", "PCS", -1, true, "2026-12-17T10:00:00+09:00"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.name").exists())
                .andExpect(jsonPath("$.error.details.unit").exists())
                .andExpect(jsonPath("$.error.details.defaultSafetyStock").exists());
        putSnapshot("ENG-OIL-5W30-1L", body("가".repeat(101), "나".repeat(51), "EA", 1, true, "2026-12-17T10:00:00+09:00"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.name").exists())
                .andExpect(jsonPath("$.error.details.category").exists());
        // 형식이 틀린 SKU
        putSnapshot("BAD_SKU!", body("부품", "엔진/오일", "EA", 1, true, "2026-12-17T10:00:00+09:00"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.sku").exists());

        assertThat(snapshot("ENG-OIL-5W30-1L").get("name")).isEqualTo("엔진오일 5W-30 1L");
        assertThat(count("SELECT count(*) FROM item_snapshot WHERE sku = 'BAD_SKU!'")).isZero();
    }

    // ===== 원본 보충 (재고 변경) =====

    @Test
    void 사본에_없는_SKU는_Item에서_채우고_재고_변경을_마친다() throws Exception {
        given(itemClient.lookup(anyCollection())).willReturn(List.of(
                new ItemData("NEW-PART-002", "새 부품 2", "엔진/오일", ItemUnit.EA, 5, true,
                        OffsetDateTime.parse("2026-12-17T10:00:00+09:00"))));

        receive("PO-2026-0101", "NEW-PART-002", 10)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lines[0].quantityAfter").value(10));

        verify(itemClient).lookup(List.of("NEW-PART-002"));
        entityManager.flush();   // 커밋하지 않으니 JPA가 모아 둔 재고 UPDATE를 SQL로 보기 전에 내보낸다
        assertThat(snapshot("NEW-PART-002").get("name")).isEqualTo("새 부품 2");
        assertThat(count("""
                SELECT s.current_qty FROM stock s JOIN warehouse w ON w.id = s.warehouse_id
                WHERE w.code = 'WH-HQ-001' AND s.sku = 'NEW-PART-002'""")).isEqualTo(10);
    }

    @Test
    void 요청하지_않은_SKU가_응답에_섞여_와도_그_사본은_바꾸지_않는다() throws Exception {
        OffsetDateTime newer = OffsetDateTime.parse("2026-12-17T10:00:00+09:00");
        given(itemClient.lookup(anyCollection())).willReturn(List.of(
                new ItemData("NEW-PART-005", "새 부품 5", "엔진/오일", ItemUnit.EA, 5, true, newer),
                new ItemData("ENG-OIL-5W30-1L", "요청 안 한 부품", "엔진/오일", ItemUnit.EA, 99, false, newer)));

        receive("PO-2026-0105", "NEW-PART-005", 1).andExpect(status().isOk());

        assertThat(snapshot("NEW-PART-005").get("name")).isEqualTo("새 부품 5");
        assertThat(snapshot("ENG-OIL-5W30-1L").get("name")).isEqualTo("엔진오일 5W-30 1L");
        assertThat(snapshot("ENG-OIL-5W30-1L").get("default_safety_stock")).isEqualTo(50);
    }

    @Test
    void 사본에_있는_SKU만이면_Item을_부르지_않는다() throws Exception {
        receive("PO-2026-0102", "RLY-12V-30A-01", 1).andExpect(status().isOk());
        verify(itemClient, never()).lookup(anyCollection());
    }

    @Test
    void Item에도_없는_SKU는_404_ITEM_NOT_FOUND이고_재고와_사본이_그대로() throws Exception {
        given(itemClient.lookup(anyCollection())).willReturn(List.of());

        receive("PO-2026-0103", "NO-SUCH-SKU", 1)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("ITEM_NOT_FOUND"))
                .andExpect(jsonPath("$.error.details.skus[0]").value("NO-SUCH-SKU"));

        assertThat(count("SELECT count(*) FROM item_snapshot WHERE sku = 'NO-SUCH-SKU'")).isZero();
        assertThat(count("SELECT count(*) FROM stock_change WHERE order_no = 'PO-2026-0103'")).isZero();
    }

    @Test
    void Item을_부를_수_없으면_503_ITEM_SERVICE_UNAVAILABLE이고_재고가_그대로() throws Exception {
        given(itemClient.lookup(anyCollection())).willThrow(new ItemUnavailableException("down", null));

        receive("PO-2026-0104", "NEW-PART-003", 1)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("ITEM_SERVICE_UNAVAILABLE"));

        assertThat(count("SELECT count(*) FROM stock_change WHERE order_no = 'PO-2026-0104'")).isZero();
        assertThat(count("SELECT count(*) FROM stock_movement WHERE source_no = 'PO-2026-0104'")).isZero();
    }

    // ===== 기동 맞춤 =====

    @Test
    void 기동_맞춤은_모든_페이지를_돌며_최신인_것만_반영한다() {
        OffsetDateTime newer = OffsetDateTime.parse("2026-12-17T10:00:00+09:00");
        given(itemClient.listAll(1, ItemSnapshotStartupSync.PAGE_SIZE)).willReturn(new ItemPage(List.of(
                new ItemData("ENG-OIL-5W30-1L", "엔진오일 기동 맞춤", "엔진/오일", ItemUnit.EA, 55, true, newer),
                new ItemData("ENG-OIL-5W30-4L", "옛 이름", "엔진/오일", ItemUnit.EA, 1, true, SEED_TIME)), 3, 2));
        given(itemClient.listAll(2, ItemSnapshotStartupSync.PAGE_SIZE)).willReturn(new ItemPage(List.of(
                new ItemData("NEW-PART-004", "새 부품 4", "외장·기타", ItemUnit.SET, 0, false, newer)), 3, 2));

        startupSync.syncAll();

        assertThat(snapshot("ENG-OIL-5W30-1L").get("name")).isEqualTo("엔진오일 기동 맞춤");
        assertThat(snapshot("ENG-OIL-5W30-4L").get("name")).isEqualTo("엔진오일 5W-30 4L");   // 같은 시각 → 그대로
        assertThat(snapshot("NEW-PART-004").get("unit")).isEqualTo("SET");
    }

    @Test
    void 기동_맞춤은_Item_장애여도_예외_없이_끝난다() {
        given(itemClient.listAll(1, ItemSnapshotStartupSync.PAGE_SIZE))
                .willThrow(new ItemUnavailableException("down", null));

        assertThatCode(() -> startupSync.syncAll()).doesNotThrowAnyException();
        assertThat(snapshot("ENG-OIL-5W30-1L").get("name")).isEqualTo("엔진오일 5W-30 1L");
    }

    // ===== 도우미 =====

    private ResultActions putSnapshot(String sku, String json) throws Exception {
        return mockMvc.perform(put("/internal/inventory/item-snapshots/{sku}", sku)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions receive(String orderNo, String sku, int quantity) throws Exception {
        return mockMvc.perform(post("/internal/inventory/stock-changes").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"changeType": "PO_RECEIVE", "orderNo": "%s", "warehouseCode": "WH-HQ-001",
                         "businessDate": "2026-12-15", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                         "lines": [{"lineNo": 1, "sku": "%s", "quantity": %d}]}""".formatted(orderNo, sku, quantity)));
    }

    private static String body(String name, String category, String unit, int defaultSafetyStock, boolean active,
                               String sourceUpdatedAt) {
        return """
                {"name": "%s", "category": "%s", "unit": "%s", "defaultSafetyStock": %d, "active": %b,
                 "sourceUpdatedAt": "%s"}""".formatted(name, category, unit, defaultSafetyStock, active, sourceUpdatedAt);
    }

    private Map<String, Object> snapshot(String sku) {
        return jdbcTemplate.queryForMap("""
                SELECT name, category, unit::text AS unit, default_safety_stock, active,
                       to_char(source_updated_at AT TIME ZONE 'Asia/Seoul', 'YYYY-MM-DD HH24:MI:SS') AS updated_kst
                FROM item_snapshot WHERE sku = ?""", sku);
    }

    private int count(String sql) {
        Integer value = jdbcTemplate.queryForObject(sql, Integer.class);
        return value == null ? 0 : value;
    }
}
