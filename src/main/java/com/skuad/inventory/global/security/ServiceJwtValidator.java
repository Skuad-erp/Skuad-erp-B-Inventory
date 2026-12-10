package com.skuad.inventory.global.security;

import java.util.List;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * 서비스 JWT 전용 클레임 검사 (서명·만료·iss는 기본 검사기가 먼저 본다).
 * - client_id가 있어야 한다: 사용자 토큰(client_id 없음)으로 내부 API를 부르면 여기서 걸린다
 * - sub = client_id (User/Auth가 둘을 같은 값으로 발급)
 * - aud에 이 서비스(inventory)가 있어야 한다: Item용으로 받은 토큰을 Inventory에 쓰지 못하게
 */
public class ServiceJwtValidator implements OAuth2TokenValidator<Jwt> {

    public static final String CLIENT_ID = "client_id";

    private final String audience;

    public ServiceJwtValidator(String audience) {
        this.audience = audience;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        String clientId = jwt.getClaimAsString(CLIENT_ID);
        if (clientId == null || clientId.isBlank()) {
            return invalid("client_id가 없습니다.");
        }
        if (!clientId.equals(jwt.getSubject())) {
            return invalid("sub와 client_id가 다릅니다.");
        }
        List<String> aud = jwt.getAudience();
        if (aud == null || !aud.contains(audience)) {
            return invalid("aud에 " + audience + "가 없습니다.");
        }
        return OAuth2TokenValidatorResult.success();
    }

    private static OAuth2TokenValidatorResult invalid(String description) {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, description, null));
    }
}
