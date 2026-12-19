package com.skuad.inventory.controller;

import java.util.List;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.skuad.inventory.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/**
 * 창고 관리 API (WH-API-01·02·03·04·06): FR-WH-01~03 기준, 시드 창고(본사 5 · 지점 80, WH-BR-016만 비활성).
 * 등록·수정이 DB를 바꾸므로 클래스 전체 @Transactional로 테스트마다 롤백한다. 권한은 SecurityConfigTest
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@Transactional
class WarehouseControllerTest {

    @Autowired
    MockMvc mockMvc;

    // ===== WH-API-02 목록 =====

    @Test
    void 기본은_활성_창고를_코드_오름차순으로_20개씩() throws Exception {
        mockMvc.perform(get("/api/warehouses"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCount").value(84))   // 85 - 비활성 1
                .andExpect(jsonPath("$.data.totalPages").value(5))
                .andExpect(jsonPath("$.data.items", hasSize(20)))
                .andExpect(jsonPath("$.data.items[0].code").value("WH-BR-001"))   // 코드 순: WH-BR-* < WH-HQ-*
                .andExpect(jsonPath("$.data.items[0].name").value("서울 강남지점"))
                .andExpect(jsonPath("$.data.items[0].type").value("BRANCH"))
                .andExpect(jsonPath("$.data.items[0].supplyWarehouse.code").value("WH-HQ-001"))
                .andExpect(jsonPath("$.data.items[0].supplyWarehouse.name").value("서울 창고"))
                .andExpect(jsonPath("$.data.items[0].address").value("서울특별시 강남구 테헤란로"))
                .andExpect(jsonPath("$.data.items[0].active").value(true))
                .andExpect(jsonPath("$.data.items[0].version").doesNotExist());
    }

    @Test
    void 유형_상태_검색어로_거른다() throws Exception {
        mockMvc.perform(get("/api/warehouses").param("type", "HQ"))
                .andExpect(jsonPath("$.data.totalCount").value(5))
                .andExpect(jsonPath("$.data.items[0].supplyWarehouse").value(nullValue()));
        mockMvc.perform(get("/api/warehouses").param("status", "INACTIVE"))
                .andExpect(jsonPath("$.data.totalCount").value(1))
                .andExpect(jsonPath("$.data.items[0].code").value("WH-BR-016"));
        mockMvc.perform(get("/api/warehouses").param("status", "ALL"))
                .andExpect(jsonPath("$.data.totalCount").value(85));
        mockMvc.perform(get("/api/warehouses").param("keyword", "강남"))   // 이름
                .andExpect(jsonPath("$.data.totalCount").value(1))
                .andExpect(jsonPath("$.data.items[0].code").value("WH-BR-001"));
        mockMvc.perform(get("/api/warehouses").param("keyword", "wh-hq"))   // 코드, 대소문자 무시
                .andExpect(jsonPath("$.data.totalCount").value(5));
        mockMvc.perform(get("/api/warehouses").param("keyword", "%"))   // 글자 그대로
                .andExpect(jsonPath("$.data.totalCount").value(0));
    }

    @Test
    void 정렬과_페이지() throws Exception {
        mockMvc.perform(get("/api/warehouses").param("sort", "code").param("direction", "desc").param("size", "10"))
                .andExpect(jsonPath("$.data.items", hasSize(10)))
                .andExpect(jsonPath("$.data.items[0].code").value("WH-HQ-005"));
        mockMvc.perform(get("/api/warehouses").param("type", "HQ").param("sort", "name"))
                .andExpect(jsonPath("$.data.items[0].name").value("광주 창고"));   // 가나다순
        mockMvc.perform(get("/api/warehouses").param("page", "99"))   // 범위 밖: 빈 목록 + 건수 유지
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", hasSize(0)))
                .andExpect(jsonPath("$.data.totalCount").value(84));
    }

    @Test
    void 허용하지_않은_검색_조건은_400_VALIDATION_ERROR() throws Exception {
        mockMvc.perform(get("/api/warehouses").param("sort", "address"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.sort").exists());
        mockMvc.perform(get("/api/warehouses").param("type", "DEALER"))
                .andExpect(jsonPath("$.error.details.type").exists());
        mockMvc.perform(get("/api/warehouses").param("size", "30"))
                .andExpect(jsonPath("$.error.details.size").exists());
        mockMvc.perform(get("/api/warehouses").param("page", "0"))
                .andExpect(jsonPath("$.error.details.page").exists());
    }

    // ===== WH-API-03 상세 =====

    @Test
    void 상세는_목록_항목과_version을_준다() throws Exception {
        mockMvc.perform(get("/api/warehouses/{code}", " wh-br-001 "))   // 정규화해서 찾음
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("WH-BR-001"))
                .andExpect(jsonPath("$.data.supplyWarehouse.code").value("WH-HQ-001"))
                .andExpect(jsonPath("$.data.version").value(0));
        mockMvc.perform(get("/api/warehouses/{code}", "WH-BR-016"))   // 비활성도 조회
                .andExpect(jsonPath("$.data.active").value(false));
        mockMvc.perform(get("/api/warehouses/{code}", "WH-BR-999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_NOT_FOUND"));
    }

    // ===== WH-API-06 선택 목록 =====

    @Test
    void 선택_목록은_활성_창고만_본사_먼저_코드순() throws Exception {
        // dev 프로필은 로그인 사용자가 없어 전체. 지점 사용자의 자기 지점만은 SecurityConfigTest에서 본다
        mockMvc.perform(get("/api/warehouses/options"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCount").value(84))
                .andExpect(jsonPath("$.data.items[0].code").value("WH-HQ-001"))
                .andExpect(jsonPath("$.data.items[0].name").value("서울 창고"))
                .andExpect(jsonPath("$.data.items[0].type").value("HQ"))
                .andExpect(jsonPath("$.data.items[4].code").value("WH-HQ-005"))
                .andExpect(jsonPath("$.data.items[5].code").value("WH-BR-001"));
    }

    // ===== WH-API-01 등록 =====

    @Test
    void 지점_창고를_등록하면_201과_Location과_상세() throws Exception {
        create("""
                {"code": " wh-br-081 ", "name": "제주 노형지점", "type": "BRANCH",
                 "supplyWarehouseCode": "wh-hq-003", "address": "제주특별자치도 제주시 노형동"}""")
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", endsWith("/api/warehouses/WH-BR-081")))
                .andExpect(jsonPath("$.data.code").value("WH-BR-081"))
                .andExpect(jsonPath("$.data.supplyWarehouse.code").value("WH-HQ-003"))
                .andExpect(jsonPath("$.data.supplyWarehouse.name").value("광주 창고"))
                .andExpect(jsonPath("$.data.active").value(true))
                .andExpect(jsonPath("$.data.version").value(0));
        mockMvc.perform(get("/api/tenancies"))   // 새 지점은 소속 목록에도 나온다
                .andExpect(jsonPath("$.data.totalCount").value(81));
    }

    @Test
    void 본사_창고는_담당_창고_없이_등록한다() throws Exception {
        create("""
                {"code": "WH-HQ-006", "name": "인천 창고", "type": "HQ"}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.supplyWarehouse").value(nullValue()))
                .andExpect(jsonPath("$.data.address").value(nullValue()));
    }

    @Test
    void 코드가_이미_있으면_400_WAREHOUSE_CODE_DUPLICATED() throws Exception {
        create("""
                {"code": "WH-BR-001", "name": "중복", "type": "BRANCH", "supplyWarehouseCode": "WH-HQ-001"}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_CODE_DUPLICATED"));
    }

    @Test
    void 신규_코드는_숫자_3자리_이상_전체_20자까지_등록된다() throws Exception {
        // FR-WH-01: 예) WH-BR-1000. 가장 긴 코드는 접두어 6자 + 숫자 14자리 = 20자
        for (String code : List.of("WH-BR-1000", "WH-BR-12345678901234")) {
            mockMvc.perform(post("/api/warehouses").contentType(MediaType.APPLICATION_JSON).content("""
                            {"code": "%s", "name": "새 지점", "type": "BRANCH", "supplyWarehouseCode": "WH-HQ-001"}""".formatted(code)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.data.code").value(code));
        }
        for (String code : List.of("WH-BR-99", "WH-BR-123456789012345")) {   // 2자리, 21자
            mockMvc.perform(post("/api/warehouses").contentType(MediaType.APPLICATION_JSON).content("""
                            {"code": "%s", "name": "새 지점", "type": "BRANCH", "supplyWarehouseCode": "WH-HQ-001"}""".formatted(code)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.details.code").exists());
        }
    }

    @Test
    void 등록_검증_오류는_400_VALIDATION_ERROR() throws Exception {
        create("""
                {"code": "WH-XX-1", "name": "", "type": "DEALER"}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.code").exists())
                .andExpect(jsonPath("$.error.details.name").exists())
                .andExpect(jsonPath("$.error.details.type").exists());
        // 접두어와 유형이 다름
        create("""
                {"code": "WH-HQ-081", "name": "잘못", "type": "BRANCH", "supplyWarehouseCode": "WH-HQ-001"}""")
                .andExpect(jsonPath("$.error.details.code").exists());
        // 지점인데 담당 창고 없음
        create("""
                {"code": "WH-BR-081", "name": "잘못", "type": "BRANCH"}""")
                .andExpect(jsonPath("$.error.details.supplyWarehouseCode").value("지점 창고는 담당 본사 창고가 필요합니다."));
        // 본사인데 담당 창고 있음
        create("""
                {"code": "WH-HQ-006", "name": "잘못", "type": "HQ", "supplyWarehouseCode": "WH-HQ-001"}""")
                .andExpect(jsonPath("$.error.details.supplyWarehouseCode").value("본사 창고에는 담당 창고를 넣을 수 없습니다."));
        // 담당 창고가 지점이거나 없는 코드
        create("""
                {"code": "WH-BR-081", "name": "잘못", "type": "BRANCH", "supplyWarehouseCode": "WH-BR-001"}""")
                .andExpect(jsonPath("$.error.details.supplyWarehouseCode").value("활성 본사 창고 코드여야 합니다."));
        create("""
                {"code": "WH-BR-081", "name": "잘못", "type": "BRANCH", "supplyWarehouseCode": "WH-HQ-999"}""")
                .andExpect(jsonPath("$.error.details.supplyWarehouseCode").exists());
    }

    // ===== WH-API-04 수정 =====

    @Test
    void 보낸_칸만_바꾸고_version이_오른다() throws Exception {
        update("WH-BR-001", """
                {"name": "서울 강남대로지점", "supplyWarehouseCode": "WH-HQ-002", "version": 0}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("서울 강남대로지점"))
                .andExpect(jsonPath("$.data.address").value("서울특별시 강남구 테헤란로"))   // 안 보낸 칸은 그대로
                .andExpect(jsonPath("$.data.supplyWarehouse.code").value("WH-HQ-002"))
                .andExpect(jsonPath("$.data.version").value(1));
        // 주소는 빈 문자열이면 지운다, 같은 코드·유형을 다시 보내는 건 허용
        update("WH-BR-001", """
                {"code": "WH-BR-001", "type": "BRANCH", "address": "", "version": 1}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.address").value(nullValue()))
                .andExpect(jsonPath("$.data.version").value(2));
    }

    @Test
    void 오래된_version이면_409_WAREHOUSE_VERSION_CONFLICT() throws Exception {
        update("WH-BR-001", """
                {"name": "먼저 수정", "version": 0}""")
                .andExpect(status().isOk());
        update("WH-BR-001", """
                {"name": "늦게 수정", "version": 0}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_VERSION_CONFLICT"))
                .andExpect(jsonPath("$.error.details.currentVersion").value(1));
    }

    @Test
    void 코드나_유형을_바꾸려고_하면_400_IMMUTABLE_FIELD() throws Exception {
        update("WH-BR-001", """
                {"code": "WH-BR-099", "type": "HQ", "version": 0}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("IMMUTABLE_FIELD"))
                .andExpect(jsonPath("$.error.details.code").exists())
                .andExpect(jsonPath("$.error.details.type").exists());
    }

    @Test
    void 수정_검증_오류() throws Exception {
        update("WH-HQ-001", """
                {"supplyWarehouseCode": "WH-HQ-002", "version": 0}""")   // 본사에 담당 창고
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.details.supplyWarehouseCode").exists());
        update("WH-BR-001", """
                {"supplyWarehouseCode": "WH-BR-002", "version": 0}""")   // 담당 창고가 지점
                .andExpect(jsonPath("$.error.details.supplyWarehouseCode").exists());
        update("WH-BR-001", """
                {"name": "  ", "version": 0}""")                          // 빈 이름
                .andExpect(jsonPath("$.error.details.name").exists());
        update("WH-BR-001", """
                {"name": "버전 없음"}""")
                .andExpect(jsonPath("$.error.details.version").exists());
        update("WH-BR-999", """
                {"name": "없음", "version": 0}""")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_NOT_FOUND"));
    }

    private ResultActions create(String body) throws Exception {
        return mockMvc.perform(post("/api/warehouses").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions update(String code, String body) throws Exception {
        return mockMvc.perform(patch("/api/warehouses/{code}", code).contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
