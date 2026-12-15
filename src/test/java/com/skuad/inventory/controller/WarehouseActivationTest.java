package com.skuad.inventory.controller;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skuad.inventory.TestcontainersConfiguration;
import com.skuad.inventory.client.SalesClient;
import com.skuad.inventory.client.SalesClient.OutboundStatus;
import com.skuad.inventory.client.SalesClient.SalesUnavailableException;
import com.skuad.inventory.domain.WarehouseType;
import com.skuad.inventory.repository.WarehouseRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/**
 * WH-API-05 창고 활성 전환 (FR-WH-04, D-10·D-23, DEC-106). Sales(SO-API-11) 호출은 가짜(@MockitoBean)로 바꿔 끼운다.
 * dev 시드는 비활성 WH-BR-016을 빼면 모든 창고에 재고가 있어서, 비활성화 성공 경로는 새로 등록한 창고(재고 없음)로 확인한다.
 * 테스트마다 롤백(@Transactional). 권한은 SecurityConfigTest
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class WarehouseActivationTest {

    private static final OutboundStatus CLEAR = new OutboundStatus(false, false);

    @Autowired
    MockMvc mockMvc;

    @Autowired
    WarehouseRepository warehouseRepository;

    @MockitoBean
    SalesClient salesClient;

    @Test
    void 재고와_출고가_없는_지점은_비활성화되고_다시_활성화할_수_있다() throws Exception {
        createHq("WH-HQ-006");
        createBranch("WH-BR-081", "WH-HQ-006");
        given(salesClient.getOutboundStatus("WH-BR-081")).willReturn(CLEAR);

        activation("wh-br-081", false)   // 코드는 정규화
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("WH-BR-081"))
                .andExpect(jsonPath("$.data.active").value(false))
                .andExpect(jsonPath("$.data.version").value(1));
        mockMvc.perform(get("/api/tenancies"))   // 비활성 지점은 소속 목록에서 빠진다
                .andExpect(jsonPath("$.data.items[?(@.code == 'WH-BR-081')]").isEmpty());

        activation("WH-BR-081", true)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.active").value(true))
                .andExpect(jsonPath("$.data.version").value(2));
        verify(salesClient).getOutboundStatus("WH-BR-081");   // 재활성화는 Sales를 부르지 않는다(비활성화 때 1번만)
    }

    @Test
    void 이미_그_상태면_바꾸지_않고_200() throws Exception {
        activation("WH-BR-016", false)   // 시드의 비활성 지점
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.active").value(false))
                .andExpect(jsonPath("$.data.version").value(0));
        activation("WH-BR-001", true)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(0));
        verify(salesClient, never()).getOutboundStatus(anyString());
    }

    @Test
    void 재고가_남은_창고는_400_WAREHOUSE_HAS_STOCK이고_Sales를_부르지_않는다() throws Exception {
        activation("WH-BR-001", false)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_HAS_STOCK"))
                .andExpect(jsonPath("$.error.details.warehouseCode").value("WH-BR-001"));
        activation("WH-HQ-001", false)
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_HAS_STOCK"));
        verify(salesClient, never()).getOutboundStatus(anyString());
        expectActive("WH-BR-001", true);
    }

    @Test
    void 도착_대기_주문이_있는_지점은_400_WAREHOUSE_HAS_SHIPPED_ORDERS() throws Exception {
        createBranch("WH-BR-081", "WH-HQ-001");
        given(salesClient.getOutboundStatus("WH-BR-081")).willReturn(new OutboundStatus(true, true));   // 둘 다면 거절이 먼저

        activation("WH-BR-081", false)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_HAS_SHIPPED_ORDERS"))
                .andExpect(jsonPath("$.error.details.warehouseCode").value("WH-BR-081"));
        expectActive("WH-BR-081", true);
    }

    @Test
    void 출고_결과_미확정이나_Sales_확인_실패면_409_WAREHOUSE_DEACTIVATION_PENDING() throws Exception {
        createBranch("WH-BR-081", "WH-HQ-001");

        given(salesClient.getOutboundStatus("WH-BR-081")).willReturn(new OutboundStatus(false, true));
        activation("WH-BR-081", false)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_DEACTIVATION_PENDING"))
                .andExpect(jsonPath("$.error.details.reason").value("UNRESOLVED_SHIPMENT"));

        given(salesClient.getOutboundStatus("WH-BR-081"))
                .willThrow(new SalesUnavailableException("timeout", null));
        activation("WH-BR-081", false)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_DEACTIVATION_PENDING"))
                .andExpect(jsonPath("$.error.details.reason").value("SALES_UNAVAILABLE"));
        expectActive("WH-BR-081", true);
    }

    @Test
    void 활성_지점의_담당_본사_창고는_400_WAREHOUSE_IN_USE_AS_SUPPLY() throws Exception {
        createHq("WH-HQ-006");
        createBranch("WH-BR-081", "WH-HQ-006");

        activation("WH-HQ-006", false)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_IN_USE_AS_SUPPLY"))
                .andExpect(jsonPath("$.error.details.reason").value("SUPPLYING_ACTIVE_BRANCH"));

        // 지점을 먼저 끄면 본사 창고도 끌 수 있다
        given(salesClient.getOutboundStatus("WH-BR-081")).willReturn(CLEAR);
        activation("WH-BR-081", false).andExpect(status().isOk());
        activation("WH-HQ-006", false)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.active").value(false));
        verify(salesClient, never()).getOutboundStatus("WH-HQ-006");   // 본사 창고는 Sales를 부르지 않는다
    }

    @Test
    void 마지막_활성_본사_창고는_400_WAREHOUSE_IN_USE_AS_SUPPLY() throws Exception {
        createHq("WH-HQ-006");
        // 시드 본사 창고 5곳은 재고·담당 지점이 있어 API로는 못 끄므로 직접 비활성으로 바꾼다(롤백됨)
        warehouseRepository.findByActiveTrueOrderByTypeAscCodeAsc().stream()
                .filter(w -> w.getType() == WarehouseType.HQ && !w.getCode().equals("WH-HQ-006"))
                .forEach(w -> w.changeActive(false));
        warehouseRepository.flush();

        activation("WH-HQ-006", false)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_IN_USE_AS_SUPPLY"))
                .andExpect(jsonPath("$.error.details.reason").value("LAST_ACTIVE_HQ"));
    }

    @Test
    void 담당_본사_창고가_비활성인_지점은_재활성화할_수_없다() throws Exception {
        createHq("WH-HQ-006");
        createBranch("WH-BR-081", "WH-HQ-006");
        given(salesClient.getOutboundStatus("WH-BR-081")).willReturn(CLEAR);
        activation("WH-BR-081", false).andExpect(status().isOk());
        activation("WH-HQ-006", false).andExpect(status().isOk());

        activation("WH-BR-081", true)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.supplyWarehouseCode").exists());

        activation("WH-HQ-006", true).andExpect(status().isOk());   // 본사 창고 재활성화는 조건 없음
        activation("WH-BR-081", true).andExpect(status().isOk());
    }

    @Test
    void 없는_창고는_404이고_active가_없으면_400() throws Exception {
        activation("WH-BR-999", false)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_NOT_FOUND"));
        mockMvc.perform(patch("/api/warehouses/{code}/activation", "WH-BR-001")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.active").exists());
    }

    // ===== 도우미 =====

    private ResultActions activation(String code, boolean active) throws Exception {
        return mockMvc.perform(patch("/api/warehouses/{code}/activation", code)
                .contentType(MediaType.APPLICATION_JSON).content("{\"active\": " + active + "}"));
    }

    private void createHq(String code) throws Exception {
        mockMvc.perform(post("/api/warehouses").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\",\"name\":\"테스트 창고\",\"type\":\"HQ\"}"))
                .andExpect(status().isCreated());
    }

    private void createBranch(String code, String supplyCode) throws Exception {
        mockMvc.perform(post("/api/warehouses").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\",\"name\":\"테스트 지점\",\"type\":\"BRANCH\",\"supplyWarehouseCode\":\""
                                + supplyCode + "\"}"))
                .andExpect(status().isCreated());
    }

    private void expectActive(String code, boolean active) throws Exception {
        mockMvc.perform(get("/api/warehouses/{code}", code))
                .andExpect(jsonPath("$.data.active").value(active));
    }
}
