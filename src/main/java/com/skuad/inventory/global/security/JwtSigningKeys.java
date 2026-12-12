package com.skuad.inventory.global.security;

import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * 토큰 서명을 확인할 공개키를 어디서 가져올지. 운영은 User/Auth JWKS 주소, 테스트는 테스트용 공개키.
 * 사용자·서비스 토큰 디코더를 각각 만들 때마다 새 디코더를 돌려준다(검사 규칙은 SecurityConfig에서 붙임).
 */
@FunctionalInterface
public interface JwtSigningKeys {

    NimbusJwtDecoder newDecoder();
}
