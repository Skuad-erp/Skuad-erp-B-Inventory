package com.skuad.inventory.global.config;

import static com.skuad.inventory.global.security.InternalCallers.allow;

import com.skuad.inventory.global.security.SecurityExceptionHandler;
import com.skuad.inventory.global.security.ServiceJwtValidator;
import java.time.Clock;
import java.util.Map;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * 보안 설정.
 * - dev: 인증 없이 모든 요청 허용(로컬 개발용. 배포·공통 EC2는 dev를 켜지 않는다)
 * - 그 외: 헬스 체크만 열고, 내부 API(/internal/**)는 서비스 JWT + API별 허용 호출자(07 게시본)로 검사한다.
 *   아직 사용자 API가 없어 /internal/** 밖은 모두 거부한다(사용자 JWT 재검증은 사용자 API를 만들 때 붙인다).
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

    @Bean
    @Profile("!dev")
    public SecurityFilterChain defaultSecurityFilterChain(HttpSecurity http, JwtDecoder jwtDecoder,
                                                          SecurityExceptionHandler handler) throws Exception {
        return commonSettings(http)
                .oauth2ResourceServer(oauth2 -> oauth2
                        .bearerTokenResolver(bearerTokenResolver())
                        .jwt(jwt -> jwt.decoder(jwtDecoder))
                        .authenticationEntryPoint(handler)
                        .accessDeniedHandler(handler))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(healthCheck()).permitAll()
                        // IV-API-01: 처리 종류별 호출자(PO_RECEIVE=procurement, SO_*=sales)는 Controller에서 한 번 더 본다
                        .requestMatchers(HttpMethod.POST, "/internal/inventory/stock-changes").access(allow("procurement", "sales"))
                        .requestMatchers(HttpMethod.GET, "/internal/inventory/stock-changes/*/*").access(allow("procurement", "sales"))   // IV-API-02 (처리 종류별 호출자는 Controller)
                        .requestMatchers(HttpMethod.POST, "/internal/inventory/stocks/availability").access(allow("sales"))             // IV-API-03
                        .requestMatchers(HttpMethod.GET, "/internal/inventory/warehouses/search").access(allow("sales"))                // IV-API-07 (아래 {code}보다 먼저)
                        .requestMatchers(HttpMethod.GET, "/internal/inventory/warehouses/*").access(allow("procurement", "sales"))      // IV-API-04
                        .requestMatchers(HttpMethod.GET, "/internal/inventory/tenancies/*").access(allow("user-auth"))                  // IV-API-05
                        .anyRequest().denyAll())
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(handler)
                        .accessDeniedHandler(handler))
                .build();
    }

    /** JWKS 공개키로 RS256 서명을 확인하고, 만료·iss(정확히 일치)·서비스 토큰 클레임을 검사한다 */
    @Bean
    @Profile("!dev")
    public JwtDecoder jwtDecoder(@Value("${inventory.auth.issuer-uri}") String issuer,
                                 @Value("${inventory.auth.jwks-uri}") String jwksUri) {
        return withServiceTokenValidation(
                NimbusJwtDecoder.withJwkSetUri(jwksUri).jwsAlgorithm(SignatureAlgorithm.RS256).build(), issuer);
    }

    /**
     * 테스트도 같은 검사를 쓰도록 분리 (테스트는 JWKS 주소 대신 테스트용 공개키로 디코더를 만든다).
     * 클레임 변환은 User/Auth 가이드와 같게: sub는 원래 자료형 그대로 두고(문자열이 아니면 sub = client_id 검사에서 걸림),
     * iat가 없거나 null이면 Spring이 exp로 채워 넣지 않게 지운다(iat 필수 검사가 실제로 동작하도록)
     */
    public static NimbusJwtDecoder withServiceTokenValidation(NimbusJwtDecoder decoder, String issuer) {
        MappedJwtClaimSetConverter converter = MappedJwtClaimSetConverter.withDefaults(Map.of("sub", value -> value));
        decoder.setClaimSetConverter(claims -> {
            Map<String, Object> converted = converter.convert(claims);
            if (claims.get("iat") == null) {   // 키가 없을 때와 "iat": null 둘 다
                converted.remove("iat");
            }
            return converted;
        });
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                new ServiceJwtValidator(AUDIENCE, Clock.systemUTC())));
        return decoder;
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

    private HttpSecurity commonSettings(HttpSecurity http) throws Exception {
        return http
                .csrf(csrf -> csrf.disable())
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .logout(logout -> logout.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
    }
}
