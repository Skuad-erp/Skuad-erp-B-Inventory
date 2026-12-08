package com.skuad.inventory.global.config;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skuad.inventory.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/**
 * dev가 아닌 프로필(배포 기준)의 임시 보안 설정: 헬스 체크만 열고 나머지는 거부.
 * 일부러 @ActiveProfiles("dev")를 붙이지 않는다.
 * 인증 처리기가 아직 없어 거부 응답은 본문 없는 403이다(인증 이슈에서 401·403 공통 응답으로 바꾼다).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class SecurityConfigTest {

    @Autowired
    MockMvc mockMvc;

    @Test
    void dev가_아니면_헬스_체크는_열려_있다() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
    }

    @Test
    void dev가_아니면_나머지_요청은_막힌다() throws Exception {
        mockMvc.perform(get("/api/warehouses")).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/warehouses")).andExpect(status().isForbidden());
        mockMvc.perform(get("/actuator/info")).andExpect(status().isForbidden());
    }
}
