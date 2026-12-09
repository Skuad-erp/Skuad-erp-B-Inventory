package com.skuad.inventory.controller;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skuad.inventory.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** IV-API-04 창고 조회 · IV-API-05 소속 확인: 07 게시본 기준, 시드 창고 85개로 확인 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
class InternalWarehouseControllerTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    // ===== IV-API-04 창고 조회 =====

    @Test
    void 지점_창고는_담당_본사_창고의_코드_이름_활성_여부까지_돌려준다() throws Exception {
        warehouse("WH-BR-001")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.code").value("WH-BR-001"))
                .andExpect(jsonPath("$.data.name").value("서울 강남지점"))
                .andExpect(jsonPath("$.data.type").value("BRANCH"))
                .andExpect(jsonPath("$.data.active").value(true))
                .andExpect(jsonPath("$.data.supplyWarehouse.code").value("WH-HQ-001"))
                .andExpect(jsonPath("$.data.supplyWarehouse.name").value("서울 창고"))
                .andExpect(jsonPath("$.data.supplyWarehouse.active").value(true));
    }

    @Test
    void 본사_창고는_담당_창고가_null이다() throws Exception {
        warehouse("WH-HQ-002")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("WH-HQ-002"))
                .andExpect(jsonPath("$.data.name").value("부산 창고"))
                .andExpect(jsonPath("$.data.type").value("HQ"))
                .andExpect(jsonPath("$.data.supplyWarehouse").value(nullValue()));
    }

    @Test
    void 비활성_지점도_200과_active_false로_돌려준다() throws Exception {
        warehouse("WH-BR-016")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("서울 중랑지점"))
                .andExpect(jsonPath("$.data.active").value(false));
    }

    @Test
    void 창고_코드는_앞뒤_공백을_지우고_대문자로_맞춰_찾는다() throws Exception {
        warehouse(" wh-br-001 ")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("WH-BR-001"));
    }

    @Test
    void 없는_창고는_404_WAREHOUSE_NOT_FOUND() throws Exception {
        warehouse("WH-BR-999")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data").value(nullValue()))
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_NOT_FOUND"));
    }

    @Test
    @Transactional // 테스트가 끝나면 넣은 창고가 롤백됨
    void 담당_창고가_본사_창고가_아니면_틀린_값을_주지_않고_500으로_드러낸다() throws Exception {
        // DB FK는 코드 존재만 보장한다: 지점의 담당 창고를 다른 지점으로 넣은 깨진 데이터(테스트 끝에 롤백)
        jdbcTemplate.update("""
                INSERT INTO warehouse (code, name, type, supply_warehouse_code)
                VALUES ('WH-BR-900', '깨진 지점', 'BRANCH', 'WH-BR-001')""");

        warehouse("WH-BR-900")
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_SERVER_ERROR"));
    }

    // ===== IV-API-05 소속 확인 =====

    @Test
    void HQ는_본사로_돌려준다() throws Exception {
        tenancy("hq")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("HQ"))
                .andExpect(jsonPath("$.data.type").value("HQ"))
                .andExpect(jsonPath("$.data.name").value("본사"))
                .andExpect(jsonPath("$.data.active").value(true));
    }

    @Test
    void 지점_창고_코드는_지점으로_돌려준다() throws Exception {
        tenancy("WH-BR-001")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("WH-BR-001"))
                .andExpect(jsonPath("$.data.type").value("BRANCH"))
                .andExpect(jsonPath("$.data.name").value("서울 강남지점"))
                .andExpect(jsonPath("$.data.active").value(true));
    }

    @Test
    void 비활성_지점도_200과_active_false로_돌려준다_소속() throws Exception {
        tenancy("WH-BR-016")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.type").value("BRANCH"))
                .andExpect(jsonPath("$.data.name").value("서울 중랑지점"))
                .andExpect(jsonPath("$.data.active").value(false));
    }

    @Test
    void 본사_창고_코드는_소속이_아니라서_404_TENANCY_NOT_FOUND() throws Exception {
        tenancy("WH-HQ-001")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("TENANCY_NOT_FOUND"));
    }

    @Test
    void 없는_소속_코드는_404_TENANCY_NOT_FOUND() throws Exception {
        tenancy("WH-BR-999")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("TENANCY_NOT_FOUND"));
    }

    private ResultActions warehouse(String code) throws Exception {
        return mockMvc.perform(get("/internal/inventory/warehouses/{warehouseCode}", code));
    }

    private ResultActions tenancy(String code) throws Exception {
        return mockMvc.perform(get("/internal/inventory/tenancies/{tenancyCode}", code));
    }
}
