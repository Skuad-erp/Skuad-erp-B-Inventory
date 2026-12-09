package com.skuad.inventory.controller;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** IV-API-03 가용 재고 조회: 07 게시본 기준, 시드 재고(부산 창고 WH-HQ-002)로 확인 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
class InternalStockControllerTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Test
    void 창고별_안전재고가_있으면_그_값과_WAREHOUSE로_돌려준다() throws Exception {
        availability("{\"warehouseCode\": \"WH-HQ-002\", \"skus\": [\"BRK-PAD-FR-001\"]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.warehouseCode").value("WH-HQ-002"))
                .andExpect(jsonPath("$.data.warehouseActive").value(true))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].sku").value("BRK-PAD-FR-001"))
                .andExpect(jsonPath("$.data.items[0].availableQuantity").value(4))
                .andExpect(jsonPath("$.data.items[0].safetyStock").value(15))
                .andExpect(jsonPath("$.data.items[0].safetyStockSource").value("WAREHOUSE"))
                .andExpect(jsonPath("$.data.missingSkus.length()").value(0));
    }

    @Test
    @Transactional
    void 창고별_안전재고가_비어_있으면_부품_기본값과_ITEM_DEFAULT로_돌려준다() throws Exception {
        // 시드는 모든 행에 창고별 값이 있어서, 한 행을 비운다(테스트 끝에 롤백)
        jdbcTemplate.update("""
                UPDATE stock SET safety_stock = NULL
                WHERE sku = 'OIL-FLT-001' AND warehouse_id = (SELECT id FROM warehouse WHERE code = 'WH-HQ-002')""");

        availability("{\"warehouseCode\": \"WH-HQ-002\", \"skus\": [\"OIL-FLT-001\"]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].availableQuantity").value(259))
                .andExpect(jsonPath("$.data.items[0].safetyStock").value(80))
                .andExpect(jsonPath("$.data.items[0].safetyStockSource").value("ITEM_DEFAULT"));
    }

    @Test
    void 재고_행이_없으면_0과_부품_기본값_없는_SKU는_missingSkus로_SKU_오름차순() throws Exception {
        // ENG-OIL-15W40-4L은 부산 창고에 재고 행이 없다(부품 기본 안전재고 0)
        availability("{\"warehouseCode\": \"WH-HQ-002\", \"skus\": [\"NO-SUCH-SKU\", \"OIL-FLT-001\", \"ENG-OIL-15W40-4L\"]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[0].sku").value("ENG-OIL-15W40-4L"))
                .andExpect(jsonPath("$.data.items[0].availableQuantity").value(0))
                .andExpect(jsonPath("$.data.items[0].safetyStock").value(0))
                .andExpect(jsonPath("$.data.items[0].safetyStockSource").value("ITEM_DEFAULT"))
                .andExpect(jsonPath("$.data.items[1].sku").value("OIL-FLT-001"))
                .andExpect(jsonPath("$.data.missingSkus.length()").value(1))
                .andExpect(jsonPath("$.data.missingSkus[0]").value("NO-SUCH-SKU"));
    }

    @Test
    void 코드는_정규화하고_같은_SKU는_하나로_합친다() throws Exception {
        availability("{\"warehouseCode\": \" wh-hq-002 \", \"skus\": [\" brk-pad-fr-001 \", \"BRK-PAD-FR-001\"]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.warehouseCode").value("WH-HQ-002"))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].sku").value("BRK-PAD-FR-001"));
    }

    @Test
    void 비활성_창고도_200과_warehouseActive_false로_돌려준다() throws Exception {
        availability("{\"warehouseCode\": \"WH-BR-016\", \"skus\": [\"OIL-FLT-001\"]}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.warehouseActive").value(false))
                .andExpect(jsonPath("$.data.items[0].availableQuantity").value(0));
    }

    @Test
    void 없는_창고는_404_WAREHOUSE_NOT_FOUND() throws Exception {
        availability("{\"warehouseCode\": \"WH-HQ-999\", \"skus\": [\"OIL-FLT-001\"]}")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_NOT_FOUND"));
    }

    @Test
    void SKU는_100개까지_받는다() throws Exception {
        availability("{\"warehouseCode\": \"WH-HQ-002\", \"skus\": " + skus(100) + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1));
    }

    @Test
    void SKU가_0개나_101개면_400_VALIDATION_ERROR() throws Exception {
        availability("{\"warehouseCode\": \"WH-HQ-002\", \"skus\": []}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.skus").exists());
        availability("{\"warehouseCode\": \"WH-HQ-002\", \"skus\": " + skus(101) + "}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.skus").exists());
    }

    @Test
    void 형식이_틀린_SKU와_빠진_창고_코드는_400_VALIDATION_ERROR() throws Exception {
        availability("{\"warehouseCode\": \"WH-HQ-002\", \"skus\": [\"BAD SKU!\", \"OIL-FLT-001\"]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.skus").value(containsString("BAD SKU!")));
        availability("{\"skus\": [\"OIL-FLT-001\"]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.warehouseCode").exists());
    }

    /** 같은 SKU를 n번 담은 JSON 배열 (개수 경계는 보낸 배열 기준) */
    private static String skus(int count) {
        return "[" + String.join(",", Collections.nCopies(count, "\"OIL-FLT-001\"")) + "]";
    }

    private ResultActions availability(String body) throws Exception {
        return mockMvc.perform(post("/internal/inventory/stocks/availability")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }
}
