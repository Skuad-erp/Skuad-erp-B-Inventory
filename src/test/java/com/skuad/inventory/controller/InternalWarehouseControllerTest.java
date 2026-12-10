package com.skuad.inventory.controller;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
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

/** IV-API-04 창고 조회 · IV-API-05 소속 확인 · IV-API-07 지점명 검색: 07 게시본 기준, 시드 창고 85개로 확인 */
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

    // ===== IV-API-07 지점명 검색 =====

    @Test
    void 지점명에_검색어가_들어간_지점_코드를_돌려준다() throws Exception {
        search("  강남 ")   // 앞뒤 공백은 지우고 찾는다
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.warehouseCodes", hasSize(1)))
                .andExpect(jsonPath("$.data.warehouseCodes[0]").value("WH-BR-001"));
    }

    @Test
    void 본사_창고는_빼고_지점만_코드_오름차순으로_돌려준다() throws Exception {
        // "부산 창고"(WH-HQ-002)는 본사 창고라 빠지고, 부산 지점 7곳만
        search("부산")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.warehouseCodes", hasSize(7)))
                .andExpect(jsonPath("$.data.warehouseCodes[0]").value("WH-BR-038"))
                .andExpect(jsonPath("$.data.warehouseCodes[6]").value("WH-BR-044"))
                .andExpect(jsonPath("$.data.warehouseCodes", not(hasItem("WH-HQ-002"))));
    }

    @Test
    void 비활성_지점도_검색된다() throws Exception {
        search("중랑")   // WH-BR-016은 비활성(폐점한 지점의 과거 발주도 찾아야 함)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.warehouseCodes[0]").value("WH-BR-016"));
    }

    @Test
    void 퍼센트와_밑줄은_글자_그대로_찾고_없으면_빈_배열이다() throws Exception {
        // 이스케이프하지 않으면 "%"·"_"가 모든 지점과 일치한다
        search("%").andExpect(status().isOk()).andExpect(jsonPath("$.data.warehouseCodes", hasSize(0)));
        search("_").andExpect(status().isOk()).andExpect(jsonPath("$.data.warehouseCodes", hasSize(0)));
        search("없는지점").andExpect(status().isOk()).andExpect(jsonPath("$.data.warehouseCodes", hasSize(0)));
    }

    @Test
    void 검색어가_없거나_공백뿐이거나_50자를_넘으면_400_VALIDATION_ERROR() throws Exception {
        mockMvc.perform(get("/internal/inventory/warehouses/search"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.keyword").exists());
        search("   ").andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.details.keyword").exists());
        search("가".repeat(51)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.details.keyword").exists());
        search("가".repeat(50)).andExpect(status().isOk());
        // 보충 문자(UTF-16 2단위)도 한 글자로 센다: 50자는 통과, 51자는 400
        search("😀".repeat(50)).andExpect(status().isOk());
        search("😀".repeat(51)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.details.keyword").exists());
    }

    private ResultActions search(String keyword) throws Exception {
        return mockMvc.perform(get("/internal/inventory/warehouses/search").param("keyword", keyword));
    }

    private ResultActions warehouse(String code) throws Exception {
        return mockMvc.perform(get("/internal/inventory/warehouses/{warehouseCode}", code));
    }

    private ResultActions tenancy(String code) throws Exception {
        return mockMvc.perform(get("/internal/inventory/tenancies/{tenancyCode}", code));
    }
}
