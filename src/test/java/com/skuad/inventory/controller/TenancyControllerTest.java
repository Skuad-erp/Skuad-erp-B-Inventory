package com.skuad.inventory.controller;

import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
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

/** TN-API-01 소속 목록: FR-TN-01·DEC-105 기준, 시드 창고(본사 5 · 지점 80, WH-BR-016만 비활성)로 확인. 인증은 SecurityConfigTest */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
class TenancyControllerTest {

    @Autowired
    MockMvc mockMvc;

    @Test
    void 기본은_본사와_활성_지점만_HQ_먼저_코드_오름차순으로() throws Exception {
        mockMvc.perform(get("/api/tenancies"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalCount").value(80))      // 본사 1 + 활성 지점 79
                .andExpect(jsonPath("$.data.items.length()").value(80))
                .andExpect(jsonPath("$.data.items[0].code").value("HQ"))
                .andExpect(jsonPath("$.data.items[0].type").value("HQ"))
                .andExpect(jsonPath("$.data.items[0].name").value("본사"))
                .andExpect(jsonPath("$.data.items[0].active").value(true))
                .andExpect(jsonPath("$.data.items[1].code").value("WH-BR-001"))
                .andExpect(jsonPath("$.data.items[1].type").value("BRANCH"))
                .andExpect(jsonPath("$.data.items[1].name").value("서울 강남지점"))
                .andExpect(jsonPath("$.data.items[79].code").value("WH-BR-080"))
                .andExpect(jsonPath("$.data.items[*].code", not(hasItem("WH-BR-016"))))          // 비활성 지점 제외
                .andExpect(jsonPath("$.data.items[1:].code", everyItem(startsWith("WH-BR-"))));  // 본사 창고는 소속이 아님
    }

    @Test
    void includeInactive면_비활성_지점도_active_false로_포함한다() throws Exception {
        mockMvc.perform(get("/api/tenancies").param("includeInactive", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCount").value(81))
                .andExpect(jsonPath("$.data.items[16].code").value("WH-BR-016"))
                .andExpect(jsonPath("$.data.items[16].active").value(false));
    }

    @Test
    void includeInactive가_참거짓이_아니면_400_REQUEST_INVALID_FORMAT() throws Exception {
        mockMvc.perform(get("/api/tenancies").param("includeInactive", "maybe"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REQUEST_INVALID_FORMAT"));
    }
}
