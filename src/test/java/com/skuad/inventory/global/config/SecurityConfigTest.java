package com.skuad.inventory.global.config;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * dev가 아닌 프로필(배포·공통 EC2 기준)의 보안 설정. 일부러 @ActiveProfiles("dev")를 붙이지 않는다.
 * User/Auth와 같은 형식(RS256, iss, sub = client_id, aud·scope = 호출 대상, 5분)의 서비스 토큰을 테스트 키로 직접 서명해서 보낸다.
 * 디코더는 운영과 같은 검사(SecurityConfig.withServiceTokenValidation)에 JWKS 주소 대신 테스트 공개키만 넣은 것.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, SecurityConfigTest.TestKeys.class})
class SecurityConfigTest {

    static final String ISSUER = "http://user-auth:8080";
    static final RSAKey KEY = generateKey();
    static final RSAKey OTHER_KEY = generateKey();

    @TestConfiguration
    static class TestKeys {
        @Bean
        @Primary
        JwtDecoder testJwtDecoder() throws JOSEException {
            return SecurityConfig.withServiceTokenValidation(
                    NimbusJwtDecoder.withPublicKey(KEY.toRSAPublicKey()).build(), ISSUER);
        }
    }

    @Autowired
    MockMvc mockMvc;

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
    void 내부_API_밖의_경로는_막힌다() throws Exception {
        mockMvc.perform(get("/api/warehouses"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_ACCESS_TOKEN_INVALID"));
        mockMvc.perform(get("/actuator/info")).andExpect(status().isUnauthorized());
        expectDenied(call(get("/api/warehouses"), "sales"));
    }

    // ===== 도우미 =====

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
