package com.skuad.inventory.global.config;

import static com.skuad.inventory.global.security.AccessRules.activeRoles;
import static com.skuad.inventory.global.security.AccessRules.activeUser;
import static com.skuad.inventory.global.security.AccessRules.callers;

import java.time.Clock;
import java.util.Map;

import com.skuad.inventory.global.security.JwtSigningKeys;
import com.skuad.inventory.global.security.NoControllerMatcher;
import com.skuad.inventory.global.security.SecurityExceptionHandler;
import com.skuad.inventory.global.security.ServiceJwtValidator;
import com.skuad.inventory.global.security.UserJwtValidator;
import com.skuad.inventory.global.security.UserRole;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * 보안 설정. Item과 같은 구조(User/Auth 「사용자 인증 가이드」·「서비스 간 인증 가이드」).
 * - dev: 인증 없이 모든 요청 허용(로컬 개발용. 배포·공통 EC2는 dev를 켜지 않는다)
 * - 그 외: 설정 두 개를 순서대로 적용한다
 *   1) /internal/** : 서비스 JWT + API별 허용 호출자(07 게시본) (먼저 적용)
 *   2) 나머지      : 사용자 JWT + ACTIVE + API별 역할, 헬스 체크만 공개. 지점의 "자기 지점만" 범위는 서비스에서 LoginUser로 검사
 *   토큰 종류마다 검사 규칙이 달라 디코더도 따로 쓴다(사용자 토큰으로 내부 API, 서비스 토큰으로 사용자 API는 모두 401).
 */
@Configuration
public class SecurityConfig {

    /** 서비스 토큰의 aud(호출 대상)로 와야 하는 값 */
    public static final String AUDIENCE = "inventory";

    @Bean
    @Profile("dev")
    public SecurityFilterChain devSecurityFilterChain(HttpSecurity http) throws Exception {
        return commonSettings(http)
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .build();
    }

    /** 운영: User/Auth JWKS 주소에서 공개키를 가져와 RS256 서명을 확인한다 */
    @Bean
    @Profile("!dev")
    public JwtSigningKeys jwtSigningKeys(@Value("${inventory.auth.jwks-uri}") String jwksUri) {
        return () -> NimbusJwtDecoder.withJwkSetUri(jwksUri).jwsAlgorithm(SignatureAlgorithm.RS256).build();
    }

    @Bean
    @Order(1)
    @Profile("!dev")
    public SecurityFilterChain internalSecurityFilterChain(HttpSecurity http, JwtSigningKeys keys,
                                                           @Value("${inventory.auth.issuer-uri}") String issuer,
                                                           SecurityExceptionHandler handler) throws Exception {
        JwtDecoder decoder = withValidation(keys.newDecoder(), issuer, new ServiceJwtValidator(AUDIENCE, Clock.systemUTC()));
        return commonSettings(http)
                .securityMatcher("/internal/**")
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.decoder(decoder).jwtAuthenticationConverter(new JwtAuthenticationConverter()))
                        .authenticationEntryPoint(handler::commenceServiceToken)
                        .accessDeniedHandler(handler::handleServiceAccessDenied))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        // IV-API-01·02: 처리 종류별 호출자(PO_RECEIVE=procurement, SO_*=sales)는 Controller에서 한 번 더 본다
                        .requestMatchers(HttpMethod.POST, "/internal/inventory/stock-changes").access(callers("procurement", "sales"))
                        .requestMatchers(HttpMethod.GET, "/internal/inventory/stock-changes/*/*").access(callers("procurement", "sales"))
                        .requestMatchers(HttpMethod.POST, "/internal/inventory/stock-changes/*/*/void").access(callers("procurement", "sales")) // IV-API-08
                        .requestMatchers(HttpMethod.POST, "/internal/inventory/stocks/availability").access(callers("sales"))             // IV-API-03
                        .requestMatchers(HttpMethod.GET, "/internal/inventory/warehouses/search").access(callers("sales"))                // IV-API-07 (아래 {code}보다 먼저)
                        .requestMatchers(HttpMethod.GET, "/internal/inventory/warehouses/*").access(callers("procurement", "sales"))      // IV-API-04
                        .requestMatchers(HttpMethod.GET, "/internal/inventory/tenancies/*").access(callers("user-auth"))                  // IV-API-05
                        .requestMatchers(HttpMethod.PUT, "/internal/inventory/item-snapshots/*").access(callers("item"))                  // IV-API-06
                        .anyRequest().denyAll())
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(handler::commenceServiceToken)
                        .accessDeniedHandler(handler::handleServiceAccessDenied))
                .build();
    }

    @Bean
    @Order(2)
    @Profile("!dev")
    public SecurityFilterChain userSecurityFilterChain(HttpSecurity http, JwtSigningKeys keys,
                                                       @Value("${inventory.auth.issuer-uri}") String issuer,
                                                       SecurityExceptionHandler handler,
                                                       NoControllerMatcher noController) throws Exception {
        JwtDecoder decoder = withValidation(keys.newDecoder(), issuer, new UserJwtValidator());
        return commonSettings(http)
                .oauth2ResourceServer(oauth2 -> oauth2
                        .bearerTokenResolver(bearerTokenResolver())
                        .jwt(jwt -> jwt.decoder(decoder).jwtAuthenticationConverter(roleConverter()))
                        .authenticationEntryPoint(handler)
                        .accessDeniedHandler(handler))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(healthCheck()).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/tenancies").access(activeUser())                            // TN-API-01: 전원
                        .requestMatchers(HttpMethod.GET, "/api/warehouses", "/api/warehouses/*").access(activeUser())       // WH-API-02·03·06: 전원(선택 목록의 지점 범위는 서비스)
                        .requestMatchers(HttpMethod.POST, "/api/warehouses").access(activeRoles(UserRole.MANAGER))        // WH-API-01: 관리 권한
                        .requestMatchers(HttpMethod.PATCH, "/api/warehouses/*").access(activeRoles(UserRole.MANAGER))     // WH-API-04: 관리 권한
                        .requestMatchers(HttpMethod.PATCH, "/api/warehouses/*/activation").access(activeRoles(UserRole.MANAGER)) // WH-API-05: 관리 권한
                        .requestMatchers(HttpMethod.GET, "/api/stocks", "/api/stocks/**").access(activeUser())             // ST-API-01~04: 전원(지점 범위는 서비스)
                        .requestMatchers(HttpMethod.PATCH, "/api/stocks/*/*/safety-stock").access(activeRoles(UserRole.MANAGER)) // ST-API-05: 관리 권한
                        .requestMatchers(HttpMethod.GET, "/api/stock-movements").access(activeUser())                      // MV-API-01: 전원(지점 범위는 서비스)
                        .requestMatchers(HttpMethod.GET, "/api/inventory/dashboard").access(activeRoles(UserRole.HQ))       // KP-API-01: 본사
                        .requestMatchers(HttpMethod.POST, "/api/stock-adjustments").access(activeRoles(UserRole.MANAGER))  // AD-API-01: 관리 권한
                        .requestMatchers(HttpMethod.GET, "/api/stock-adjustments/*").access(activeRoles(UserRole.MANAGER)) // AD-API-02·03: 관리 권한
                        .requestMatchers(HttpMethod.POST, "/api/stock-usages").access(activeRoles(UserRole.BRANCH))         // US-API-01: 지점장·지점 직원
                        // 없는 경로·지원하지 않는 메서드만 통과 → 404·405. 규칙을 빠뜨린 API는 아래 denyAll에서 막힌다
                        .requestMatchers(noController).access(activeUser())
                        .anyRequest().denyAll())
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(handler)
                        .accessDeniedHandler(handler))
                .build();
    }

    /**
     * 서명 검사에 만료·iss(정확히 일치)·토큰 종류별 클레임 검사를 붙인다.
     * 클레임 변환은 User/Auth 가이드와 같게: sub는 원래 자료형 그대로 두고,
     * iat가 없거나 null이면 Spring이 exp로 채워 넣지 않게 지운다(iat 필수 검사가 실제로 동작하도록)
     */
    private static JwtDecoder withValidation(NimbusJwtDecoder decoder, String issuer, OAuth2TokenValidator<Jwt> claims) {
        MappedJwtClaimSetConverter converter = MappedJwtClaimSetConverter.withDefaults(Map.of("sub", value -> value));
        decoder.setClaimSetConverter(raw -> {
            Map<String, Object> converted = converter.convert(raw);
            if (raw.get("iat") == null) {   // 키가 없을 때와 "iat": null 둘 다
                converted.remove("iat");
            }
            return converted;
        });
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer), claims));
        return decoder;
    }

    /** role 클레임을 ROLE_ 권한으로 바꾼다(hasAnyRole("HQ_MANAGER") = ROLE_HQ_MANAGER) */
    private static JwtAuthenticationConverter roleConverter() {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("role");
        authorities.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }

    /** 헬스 체크는 잘못된 Bearer 토큰이 붙어 와도 토큰을 읽지 않고 통과시킨다 */
    private static BearerTokenResolver bearerTokenResolver() {
        DefaultBearerTokenResolver resolver = new DefaultBearerTokenResolver();
        RequestMatcher health = healthCheck();
        return request -> health.matches(request) ? null : resolver.resolve(request);
    }

    private static RequestMatcher healthCheck() {
        return request -> PathPatternRequestMatcher.pathPattern("/actuator/health").matches(request)
                || PathPatternRequestMatcher.pathPattern("/actuator/health/**").matches(request);
    }

    private static HttpSecurity commonSettings(HttpSecurity http) throws Exception {
        return http
                .csrf(csrf -> csrf.disable())
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .logout(logout -> logout.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
    }
}
