package com.skuad.inventory.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.skuad.inventory.TestcontainersConfiguration;
import com.skuad.inventory.global.security.JwtSigningKeys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * dev가 아닌 프로필(배포·공통 EC2 기준)의 보안 설정. 일부러 @ActiveProfiles("dev")를 붙이지 않는다.
 * User/Auth와 같은 형식의 서비스 토큰(RS256, iss, sub = client_id, aud·scope = 호출 대상, 5분)과
 * 사용자 토큰(sub·name·role·tenancy_*·status·sid, 30분)을 테스트 키로 직접 서명해서 보낸다.
 * 운영과 같은 검사 규칙에 공개키만 테스트 키로 바꾼다(@Primary JwtSigningKeys).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, SecurityConfigTest.TestKeys.class,
        SecurityConfigTest.RuleMissingController.class})
class SecurityConfigTest {

    static final String ISSUER = "http://user-auth:8080";
    static final RSAKey KEY = generateKey();
    static final RSAKey OTHER_KEY = generateKey();
    static final String SNAPSHOT_BODY = """
            {"name": "엔진오일 5W-30 1L", "category": "엔진/오일", "unit": "EA", "defaultSafetyStock": 50,
             "active": true, "sourceUpdatedAt": "2000-01-01T00:00:00Z"}""";

    /** 컨트롤러는 있는데 SecurityConfig에 규칙이 없는 API (이 테스트에서만 등록) */
    @RestController
    static class RuleMissingController {
        @GetMapping("/api/rule-missing")
        String ruleMissing() {
            return "열리면 안 됨";
        }
    }

    @TestConfiguration
    static class TestKeys {
        @Bean
        @Primary
        JwtSigningKeys testSigningKeys() throws JOSEException {
            var publicKey = KEY.toRSAPublicKey();
            return () -> NimbusJwtDecoder.withPublicKey(publicKey).build();
        }
    }

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    // ===== 공개 경로 =====

    @Test
    void 헬스_체크는_토큰_없이도_잘못된_토큰이_붙어도_열려_있다() throws Exception {
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mockMvc.perform(get("/actuator/health").header(HttpHeaders.AUTHORIZATION, "Bearer broken"))
                .andExpect(status().isOk());
    }

    // ===== 401 AUTH_SERVICE_TOKEN_INVALID =====

    @Test
    void 내부_API에_토큰이_없으면_401_AUTH_SERVICE_TOKEN_INVALID() throws Exception {
        mockMvc.perform(get("/internal/inventory/warehouses/WH-BR-001"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data").value(nullValue()))
                .andExpect(jsonPath("$.error.code").value("AUTH_SERVICE_TOKEN_INVALID"))
                .andExpect(jsonPath("$.error.details").value(nullValue()));
    }

    @Test
    void 만료_다른_서명_다른_발급자_다른_aud_토큰은_401() throws Exception {
        expectInvalid(token("sales", claims -> claims
                .issuedAt(Instant.now().minus(10, ChronoUnit.MINUTES))
                .expiresAt(Instant.now().minus(5, ChronoUnit.MINUTES))), KEY);
        expectInvalid(token("sales", claims -> { }), OTHER_KEY);
        expectInvalid(token("sales", claims -> claims.issuer("http://user-auth:8080/")), KEY);   // iss는 끝 / 까지 정확히 일치
        expectInvalid(token("sales", claims -> claims.audience(List.of("item"))), KEY);
        expectInvalid(token("sales", claims -> claims.audience(List.of("inventory", "item"))), KEY);   // 대상은 하나만
        expectInvalid(token("sales", claims -> claims.claim("scope", List.of("item"))), KEY);
    }

    @Test
    void 발급_시각이_없는_토큰은_401() throws Exception {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        JwtClaimsSet.Builder noIat = JwtClaimsSet.builder().issuer(ISSUER).expiresAt(now.plus(5, ChronoUnit.MINUTES))
                .subject("sales").claim("client_id", "sales")
                .audience(List.of("inventory")).claim("scope", List.of("inventory"));
        expectInvalid(noIat, KEY);
    }

    @Test
    void 발급_시각이_null인_토큰은_401이고_숫자면_통과한다() throws Exception {
        // JwtClaimsSet은 null 클레임을 못 만들어서 JSON 본문을 직접 서명한다. aud는 User/Auth 규격대로 문자열 하나
        long now = Instant.now().getEpochSecond();
        String body = """
                {"iss": "%s", "sub": "sales", "client_id": "sales", "aud": "inventory", "scope": ["inventory"],
                 "iat": %s, "exp": %d}""";
        mockMvc.perform(get("/internal/inventory/warehouses/search").param("keyword", "강남")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + signRaw(body.formatted(ISSUER, now, now + 300))))
                .andExpect(status().isOk());
        mockMvc.perform(get("/internal/inventory/warehouses/search").param("keyword", "강남")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + signRaw(body.formatted(ISSUER, "null", now + 300))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_SERVICE_TOKEN_INVALID"));
    }

    @Test
    void 사용자_토큰이나_sub와_client_id가_다른_토큰은_401() throws Exception {
        // 사용자 Access 토큰: client_id 없이 사번·역할·세션
        JwtClaimsSet.Builder user = JwtClaimsSet.builder().issuer(ISSUER).subject("HQ001")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plus(5, ChronoUnit.MINUTES))
                .claim("role", "HQ_MANAGER").claim("sid", UUID.randomUUID().toString());
        expectInvalid(user, KEY);
        expectInvalid(token("sales", claims -> claims.subject("procurement")), KEY);
    }

    // ===== 허용 호출자 =====

    @Test
    void 허용된_호출자는_통과한다() throws Exception {
        call(get("/internal/inventory/warehouses/search").param("keyword", "강남"), "sales")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.warehouseCodes[0]").value("WH-BR-001"));
        call(get("/internal/inventory/warehouses/WH-BR-001"), "procurement").andExpect(status().isOk());
        call(get("/internal/inventory/warehouses/WH-BR-001"), "sales").andExpect(status().isOk());
        call(get("/internal/inventory/tenancies/HQ"), "user-auth").andExpect(status().isOk());
        call(post("/internal/inventory/stocks/availability").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"warehouseCode": "WH-HQ-001", "skus": ["ENG-OIL-5W30-1L"]}"""), "sales")
                .andExpect(status().isOk());
        // IV-API-06: 시드 사본과 같은 원본 시각이라 바뀌지 않는다(다른 테스트가 보는 사본을 지킨다)
        call(put("/internal/inventory/item-snapshots/ENG-OIL-5W30-1L").contentType(MediaType.APPLICATION_JSON)
                .content(SNAPSHOT_BODY), "item")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.applied").value(false));
    }

    @Test
    void 허용되지_않은_호출자는_403_AUTH_ACCESS_DENIED() throws Exception {
        expectDenied(call(get("/internal/inventory/warehouses/search").param("keyword", "강남"), "procurement"));
        expectDenied(call(get("/internal/inventory/warehouses/WH-BR-001"), "user-auth"));
        expectDenied(call(get("/internal/inventory/tenancies/HQ"), "sales"));
        expectDenied(call(post("/internal/inventory/stocks/availability").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"warehouseCode": "WH-HQ-001", "skus": ["ENG-OIL-5W30-1L"]}"""), "procurement"));
        expectDenied(call(post("/internal/inventory/stock-changes").contentType(MediaType.APPLICATION_JSON)
                .content("{}"), "item"));
        for (String caller : List.of("sales", "procurement", "user-auth")) {
            expectDenied(call(put("/internal/inventory/item-snapshots/ENG-OIL-5W30-1L").contentType(MediaType.APPLICATION_JSON)
                    .content(SNAPSHOT_BODY), caller));
        }
    }

    @Test
    void 재고_변경은_처리_종류별_호출자가_아니면_403이고_재고를_바꾸지_않는다() throws Exception {
        // PO_RECEIVE는 procurement만: sales가 보내면 거부 (DB를 보기 전에 막힌다)
        expectDenied(call(post("/internal/inventory/stock-changes").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"changeType": "PO_RECEIVE", "orderNo": "PO-2026-0004", "warehouseCode": "WH-HQ-001",
                         "businessDate": "2026-12-15", "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                         "lines": [{"lineNo": 1, "sku": "RLY-12V-30A-01", "quantity": 100}]}"""), "sales"))
                .andExpect(jsonPath("$.error.details.allowedCaller").value("procurement"));
        // SO_SHIP은 sales만
        expectDenied(call(post("/internal/inventory/stock-changes").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"changeType": "SO_SHIP", "orderNo": "SO-2026-0004", "warehouseCode": "WH-HQ-001",
                         "destinationWarehouseCode": "WH-BR-001", "businessDate": "2026-12-15",
                         "actor": {"employeeNumber": "HQ002", "name": "박철수"},
                         "lines": [{"lineNo": 1, "sku": "ENG-OIL-5W30-1L", "quantity": 30}]}"""), "procurement"))
                .andExpect(jsonPath("$.error.details.allowedCaller").value("sales"));
    }

    @Test
    void 재고_변경_결과_조회도_처리_종류별_호출자만_부를_수_있다() throws Exception {
        call(get("/internal/inventory/stock-changes/SO-2026-0999/SO_SHIP"), "sales")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("NOT_APPLIED"));
        call(get("/internal/inventory/stock-changes/PO-2026-0999/PO_RECEIVE"), "procurement")
                .andExpect(status().isOk());
        expectDenied(call(get("/internal/inventory/stock-changes/SO-2026-0999/SO_SHIP"), "procurement"))
                .andExpect(jsonPath("$.error.details.allowedCaller").value("sales"));
        expectDenied(call(get("/internal/inventory/stock-changes/PO-2026-0999/PO_RECEIVE"), "item"));
    }

    @Test
    void 반영_막기도_처리_종류별_호출자만_부를_수_있다() throws Exception {
        // 이 클래스는 롤백하지 않으므로 다른 테스트가 쓰지 않는 주문번호만 막는다
        call(post("/internal/inventory/stock-changes/SO-2026-0998/SO_SHIP/void"), "sales")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("VOIDED"));
        call(post("/internal/inventory/stock-changes/PO-2026-0998/PO_RECEIVE/void"), "procurement")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("VOIDED"));
        expectDenied(call(post("/internal/inventory/stock-changes/SO-2026-0997/SO_SHIP/void"), "procurement"))
                .andExpect(jsonPath("$.error.details.allowedCaller").value("sales"));
        expectDenied(call(post("/internal/inventory/stock-changes/PO-2026-0997/PO_RECEIVE/void"), "item"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT caller_service FROM stock_change_void WHERE order_no = 'PO-2026-0998'", String.class))
                .isEqualTo("procurement");
    }

    // ===== 사용자 API: 사용자 토큰 =====

    @Test
    void 소속_목록은_ACTIVE인_모든_역할이_볼_수_있다() throws Exception {
        for (String[] user : ALL_USERS) {
            mockMvc.perform(get("/api/tenancies").header(HttpHeaders.AUTHORIZATION,
                            bearer(userToken(user[0], user[1], "ACTIVE", c -> { }))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.items[0].code").value("HQ"));
        }
    }

    @Test
    void 사용자_API에_토큰이_없거나_틀리면_401_AUTH_ACCESS_TOKEN_INVALID() throws Exception {
        mockMvc.perform(get("/api/tenancies"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(jsonPath("$.error.code").value("AUTH_ACCESS_TOKEN_INVALID"));
        expectInvalidUser(userToken("HQ_MANAGER", "HQ", "ACTIVE", c -> c
                .issuedAt(Instant.now().minus(40, ChronoUnit.MINUTES))
                .expiresAt(Instant.now().minus(10, ChronoUnit.MINUTES))));                          // 만료
        expectInvalidUser(userToken("HQ_MANAGER", "HQ", "SUSPENDED", c -> { }));                    // 정지 계정
        expectInvalidUser(userToken("HQ_STAFF", "WH-BR-001", "ACTIVE", c -> { }));                  // 본사 역할 + 지점 소속
        expectInvalidUser(userToken("BRANCH_STAFF", "WH-BR-001", "ACTIVE",
                c -> c.claim("tenancy_type", "HQ")));                                                // 지점 역할 + 본사 유형
        expectInvalidUser(token("sales", c -> { }));                                                // 서비스 토큰
    }

    @Test
    void 비밀번호_변경_전_PENDING은_403_AUTH_PASSWORD_CHANGE_REQUIRED() throws Exception {
        mockMvc.perform(get("/api/tenancies").header(HttpHeaders.AUTHORIZATION,
                        bearer(userToken("BRANCH_STAFF", "WH-BR-001", "PENDING", c -> { }))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("AUTH_PASSWORD_CHANGE_REQUIRED"));
    }

    @Test
    void 목록에_없는_경로도_토큰이_없으면_401() throws Exception {
        mockMvc.perform(get("/api/not-defined"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_ACCESS_TOKEN_INVALID"));
        mockMvc.perform(get("/actuator/info")).andExpect(status().isUnauthorized());
    }

    @Test
    void 지원하지_않는_메서드는_405와_Allow_없는_경로는_404() throws Exception {
        String active = bearer(userToken("HQ_MANAGER", "HQ", "ACTIVE", c -> { }));
        mockMvc.perform(delete("/api/warehouses").header(HttpHeaders.AUTHORIZATION, active))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string(HttpHeaders.ALLOW, allOf(containsString("GET"), containsString("POST"))))
                .andExpect(jsonPath("$.error.code").value("REQUEST_METHOD_NOT_ALLOWED"));
        mockMvc.perform(get("/api/not-defined").header(HttpHeaders.AUTHORIZATION, active))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("ENDPOINT_NOT_FOUND"));
        // 토큰이 없으면 401, 비밀번호 변경 전이면 403이 먼저다
        mockMvc.perform(delete("/api/warehouses")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/warehouses").header(HttpHeaders.AUTHORIZATION, bearer(userToken("HQ_MANAGER", "HQ", "PENDING", c -> { }))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("AUTH_PASSWORD_CHANGE_REQUIRED"));
    }

    @Test
    void 권한_규칙을_빠뜨린_API와_api_밖의_경로는_그대로_막힌다() throws Exception {
        String active = bearer(userToken("HQ_MANAGER", "HQ", "ACTIVE", c -> { }));
        for (String path : List.of("/api/rule-missing", "/actuator/info", "/not-api")) {
            mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, active))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error.code").value("AUTH_ACCESS_DENIED"));
        }
    }

    @Test
    void 창고_목록_상세는_ACTIVE인_모든_역할이_볼_수_있다() throws Exception {
        for (String[] user : ALL_USERS) {
            String bearer = bearer(userToken(user[0], user[1], "ACTIVE", c -> { }));
            mockMvc.perform(get("/api/warehouses").header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isOk());
            mockMvc.perform(get("/api/warehouses/WH-HQ-001").header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void 창고_선택_목록은_본사는_전체_지점은_자기_지점만() throws Exception {
        mockMvc.perform(get("/api/warehouses/options").header(HttpHeaders.AUTHORIZATION,
                        bearer(userToken("HQ_STAFF", "HQ", "ACTIVE", c -> { }))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCount").value(84));
        mockMvc.perform(get("/api/warehouses/options").header(HttpHeaders.AUTHORIZATION,
                        bearer(userToken("BRANCH_STAFF", "WH-BR-001", "ACTIVE", c -> { }))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCount").value(1))
                .andExpect(jsonPath("$.data.items[0].code").value("WH-BR-001"));
    }

    @Test
    void 창고_등록_수정_활성_전환은_관리_권한만() throws Exception {
        // 빈 본문: 권한을 통과하면 400(입력 검증), 막히면 403. DB는 바뀌지 않는다
        for (String role : List.of("ADMIN", "HQ_MANAGER")) {
            String bearer = bearer(userToken(role, "HQ", "ACTIVE", c -> { }));
            mockMvc.perform(post("/api/warehouses").header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(patch("/api/warehouses/WH-BR-001").header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(patch("/api/warehouses/WH-BR-001/activation").header(HttpHeaders.AUTHORIZATION, bearer)
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isBadRequest());
        }
        for (String[] user : new String[][]{{"HQ_STAFF", "HQ"}, {"BRANCH_MANAGER", "WH-BR-001"}, {"BRANCH_STAFF", "WH-BR-001"}}) {
            String bearer = bearer(userToken(user[0], user[1], "ACTIVE", c -> { }));
            expectDenied(mockMvc.perform(post("/api/warehouses").header(HttpHeaders.AUTHORIZATION, bearer)
                    .contentType(MediaType.APPLICATION_JSON).content("{}")));
            expectDenied(mockMvc.perform(patch("/api/warehouses/WH-BR-001").header(HttpHeaders.AUTHORIZATION, bearer)
                    .contentType(MediaType.APPLICATION_JSON).content("{}")));
            expectDenied(mockMvc.perform(patch("/api/warehouses/WH-BR-001/activation").header(HttpHeaders.AUTHORIZATION, bearer)
                    .contentType(MediaType.APPLICATION_JSON).content("{}")));
        }
    }

    @Test
    void 재고_목록과_상단_지표는_전원_지점은_자기_지점만() throws Exception {
        // dev가 아니라 데모 재고가 없으므로 두 지점에 재고 행을 하나씩 넣고 끝나면 지운다(이 클래스는 롤백하지 않음)
        String insert = """
                INSERT INTO stock (warehouse_id, sku, current_qty, safety_stock)
                SELECT id, 'BRK-PAD-FR-001', ?, 10 FROM warehouse WHERE code = ?""";
        jdbcTemplate.update(insert, 0, "WH-BR-001");
        jdbcTemplate.update(insert, 5, "WH-BR-002");
        try {
            for (String[] user : ALL_USERS) {
                String bearer = bearer(userToken(user[0], user[1], "ACTIVE", c -> { }));
                boolean headquarters = "HQ".equals(user[1]);
                mockMvc.perform(get("/api/stocks").header(HttpHeaders.AUTHORIZATION, bearer))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.totalCount").value(headquarters ? 2 : 1));
                mockMvc.perform(get("/api/stocks/summary").header(HttpHeaders.AUTHORIZATION, bearer))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.outOfStockCount").value(1))           // WH-BR-001의 0개 행
                        .andExpect(jsonPath("$.data.shortageCount").value(headquarters ? 1 : 0));
            }
            String branch = bearer(userToken("BRANCH_STAFF", "WH-BR-001", "ACTIVE", c -> { }));
            mockMvc.perform(get("/api/stocks").param("warehouseCodes", "WH-BR-001").header(HttpHeaders.AUTHORIZATION, branch))
                    .andExpect(jsonPath("$.data.items[0].warehouseCode").value("WH-BR-001"));
            // 다른 지점을 직접 고르면 존재를 숨기고 404
            mockMvc.perform(get("/api/stocks").param("warehouseCodes", "WH-BR-001", "WH-BR-002").header(HttpHeaders.AUTHORIZATION, branch))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("WAREHOUSE_NOT_FOUND"))
                    .andExpect(jsonPath("$.error.details.warehouseCode").value("WH-BR-002"));

            // 자기 지점이 비활성이면 기본 조회에서는 빠지고, 직접 고르면 보인다(PR #25 리뷰)
            jdbcTemplate.update("UPDATE warehouse SET active = false WHERE code = 'WH-BR-001'");
            mockMvc.perform(get("/api/stocks").header(HttpHeaders.AUTHORIZATION, branch))
                    .andExpect(jsonPath("$.data.totalCount").value(0));
            mockMvc.perform(get("/api/stocks/summary").header(HttpHeaders.AUTHORIZATION, branch))
                    .andExpect(jsonPath("$.data.outOfStockCount").value(0));
            mockMvc.perform(get("/api/stocks").param("warehouseCodes", "WH-BR-001").header(HttpHeaders.AUTHORIZATION, branch))
                    .andExpect(jsonPath("$.data.totalCount").value(1));
        } finally {
            jdbcTemplate.update("UPDATE warehouse SET active = true WHERE code = 'WH-BR-001'");
            jdbcTemplate.update("DELETE FROM stock WHERE sku = 'BRK-PAD-FR-001' AND warehouse_id IN "
                    + "(SELECT id FROM warehouse WHERE code IN ('WH-BR-001', 'WH-BR-002'))");
        }
    }

    @Test
    void 부품별_상세_단건은_지점이_자기_지점만_안전재고_수정은_관리_권한만() throws Exception {
        String insert = """
                INSERT INTO stock (warehouse_id, sku, current_qty, safety_stock)
                SELECT id, 'BRK-PAD-FR-001', ?, 10 FROM warehouse WHERE code = ?""";
        jdbcTemplate.update(insert, 3, "WH-BR-001");
        jdbcTemplate.update(insert, 5, "WH-BR-002");
        try {
            String branch = bearer(userToken("BRANCH_STAFF", "WH-BR-001", "ACTIVE", c -> { }));
            String headquarters = bearer(userToken("HQ_STAFF", "HQ", "ACTIVE", c -> { }));
            // ST-API-03: 지점은 자기 지점 줄만, 자기 지점에 재고 행이 없는 부품은 404
            mockMvc.perform(get("/api/stocks/items/BRK-PAD-FR-001").header(HttpHeaders.AUTHORIZATION, branch))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.warehouses.length()").value(1))
                    .andExpect(jsonPath("$.data.warehouses[0].warehouseCode").value("WH-BR-001"));
            mockMvc.perform(get("/api/stocks/items/BRK-PAD-FR-001").header(HttpHeaders.AUTHORIZATION, headquarters))
                    .andExpect(jsonPath("$.data.warehouses.length()").value(2));
            mockMvc.perform(get("/api/stocks/items/OIL-FLT-001").header(HttpHeaders.AUTHORIZATION, branch))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("STOCK_NOT_FOUND"));
            // ST-API-04: 다른 지점 창고는 404
            mockMvc.perform(get("/api/stocks/WH-BR-001/BRK-PAD-FR-001").header(HttpHeaders.AUTHORIZATION, branch))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.currentQuantity").value(3));
            mockMvc.perform(get("/api/stocks/WH-BR-002/BRK-PAD-FR-001").header(HttpHeaders.AUTHORIZATION, branch))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("WAREHOUSE_NOT_FOUND"));
            // ST-API-05: 관리 권한만. 빈 본문이라 권한을 통과하면 400, 막히면 403(DB는 안 바뀜)
            for (String[] user : ALL_USERS) {
                String bearer = bearer(userToken(user[0], user[1], "ACTIVE", c -> { }));
                ResultActions result = mockMvc.perform(patch("/api/stocks/WH-BR-001/BRK-PAD-FR-001/safety-stock")
                        .header(HttpHeaders.AUTHORIZATION, bearer).contentType(MediaType.APPLICATION_JSON).content("{}"));
                if (user[0].equals("ADMIN") || user[0].equals("HQ_MANAGER")) {
                    result.andExpect(status().isBadRequest());
                } else {
                    expectDenied(result);
                }
            }
        } finally {
            jdbcTemplate.update("DELETE FROM stock WHERE sku = 'BRK-PAD-FR-001' AND warehouse_id IN "
                    + "(SELECT id FROM warehouse WHERE code IN ('WH-BR-001', 'WH-BR-002'))");
        }
    }

    @Test
    void 재고_조정과_조정_조회_일치율은_관리_권한만() throws Exception {
        // 빈 본문: 권한을 통과하면 400(입력 검증), 막히면 403. 조회는 통과하면 404(없는 번호)·200(일치율). DB는 바뀌지 않는다
        for (String[] user : ALL_USERS) {
            String bearer = bearer(userToken(user[0], user[1], "ACTIVE", c -> { }));
            ResultActions adjust = mockMvc.perform(post("/api/stock-adjustments").header(HttpHeaders.AUTHORIZATION, bearer)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"version\": null}"));
            ResultActions detail = mockMvc.perform(get("/api/stock-adjustments/ADJ-2000-9999").header(HttpHeaders.AUTHORIZATION, bearer));
            ResultActions rate = mockMvc.perform(get("/api/stock-adjustments/stocktake-match-rate").header(HttpHeaders.AUTHORIZATION, bearer));
            if (user[0].equals("ADMIN") || user[0].equals("HQ_MANAGER")) {
                adjust.andExpect(status().isBadRequest());
                detail.andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("ADJUSTMENT_NOT_FOUND"));
                rate.andExpect(status().isOk());
            } else {
                expectDenied(adjust);
                expectDenied(detail);
                expectDenied(rate);
            }
        }
    }

    @Test
    void 현장_사용_출고는_지점장과_지점_직원만() throws Exception {
        // 빈 본문: 권한을 통과하면 400(입력 검증), 막히면 403. DB는 바뀌지 않는다(DEC-96)
        for (String[] user : ALL_USERS) {
            String bearer = bearer(userToken(user[0], user[1], "ACTIVE", c -> { }));
            ResultActions result = mockMvc.perform(post("/api/stock-usages").header(HttpHeaders.AUTHORIZATION, bearer)
                    .contentType(MediaType.APPLICATION_JSON).content("{}"));
            if (user[0].startsWith("BRANCH_")) {
                result.andExpect(status().isBadRequest());
            } else {
                expectDenied(result);
            }
        }
    }

    @Test
    void 이동_이력은_전원_지점은_자기_지점만_대시보드는_본사만() throws Exception {
        for (String[] user : ALL_USERS) {
            String bearer = bearer(userToken(user[0], user[1], "ACTIVE", c -> { }));
            boolean headquarters = "HQ".equals(user[1]);
            mockMvc.perform(get("/api/stock-movements").header(HttpHeaders.AUTHORIZATION, bearer))
                    .andExpect(status().isOk());
            ResultActions dashboard = mockMvc.perform(get("/api/inventory/dashboard").header(HttpHeaders.AUTHORIZATION, bearer));
            if (headquarters) {
                dashboard.andExpect(status().isOk());
            } else {
                expectDenied(dashboard);
            }
        }
        String branch = bearer(userToken("BRANCH_STAFF", "WH-BR-001", "ACTIVE", c -> { }));
        mockMvc.perform(get("/api/stock-movements").param("warehouseCodes", "WH-BR-001").header(HttpHeaders.AUTHORIZATION, branch))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/stock-movements").param("warehouseCodes", "WH-BR-002").header(HttpHeaders.AUTHORIZATION, branch))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("WAREHOUSE_NOT_FOUND"));
    }

    // ===== 도우미 =====

    /** {역할, 소속 코드}: 시드 사용자 기준 (지점은 강남 WH-BR-001) */
    static final String[][] ALL_USERS = {
            {"ADMIN", "HQ"}, {"HQ_MANAGER", "HQ"}, {"HQ_STAFF", "HQ"},
            {"BRANCH_MANAGER", "WH-BR-001"}, {"BRANCH_STAFF", "WH-BR-001"}};

    /** User/Auth AccessTokenService와 같은 클레임: sub(사번)·name·role·tenancy_type·tenancy_code·status·sid, 30분 */
    private static JwtClaimsSet.Builder userToken(String role, String tenancyCode, String status,
                                                  Consumer<JwtClaimsSet.Builder> customize) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        String tenancyType = "HQ".equals(tenancyCode) ? "HQ" : "BRANCH";
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(ISSUER).issuedAt(now).expiresAt(now.plus(30, ChronoUnit.MINUTES))
                .subject("HQ001").claim("name", "테스트")
                .claim("role", role).claim("tenancy_type", tenancyType).claim("tenancy_code", tenancyCode)
                .claim("status", status).claim("sid", 1L);
        customize.accept(claims);
        return claims;
    }

    private static String bearer(JwtClaimsSet.Builder claims) {
        return "Bearer " + sign(claims, KEY);
    }

    private void expectInvalidUser(JwtClaimsSet.Builder claims) throws Exception {
        mockMvc.perform(get("/api/tenancies").header(HttpHeaders.AUTHORIZATION, bearer(claims)))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\""))
                .andExpect(jsonPath("$.error.code").value("AUTH_ACCESS_TOKEN_INVALID"));
    }

    /** User/Auth ServiceTokenService와 같은 클레임: sub = client_id = 호출자, aud = scope = [inventory], 5분 */
    private static JwtClaimsSet.Builder token(String caller, Consumer<JwtClaimsSet.Builder> customize) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(ISSUER).issuedAt(now).expiresAt(now.plus(5, ChronoUnit.MINUTES))
                .subject(caller).claim("client_id", caller)
                .audience(List.of("inventory")).claim("scope", List.of("inventory"));
        customize.accept(claims);
        return claims;
    }

    private static String sign(JwtClaimsSet.Builder claims, RSAKey key) {
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(key.getKeyID()).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }

    private static String signRaw(String payloadJson) throws JOSEException {
        JWSObject jws = new JWSObject(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(),
                new Payload(payloadJson));
        jws.sign(new RSASSASigner(KEY));
        return jws.serialize();
    }

    private ResultActions call(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
                               String caller) throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + sign(token(caller, c -> { }), KEY)));
    }

    private void expectInvalid(JwtClaimsSet.Builder claims, RSAKey key) throws Exception {
        mockMvc.perform(get("/internal/inventory/warehouses/WH-BR-001")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + sign(claims, key)))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\""))
                .andExpect(jsonPath("$.error.code").value("AUTH_SERVICE_TOKEN_INVALID"));
    }

    private static ResultActions expectDenied(ResultActions result) throws Exception {
        return result.andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("AUTH_ACCESS_DENIED"));
    }

    private static RSAKey generateKey() {
        try {
            return new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString()).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }
}
