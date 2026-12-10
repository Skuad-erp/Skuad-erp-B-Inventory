package com.skuad.inventory.global.security;

import java.time.Clock;
import java.util.List;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * 서비스 JWT 전용 클레임 검사. User/Auth 「백엔드 서비스 간 인증 가이드」의 ServiceJwtValidator 기준(서명·iss는 기본 검사기가 먼저 본다).
 * - client_id: 빈 값이 아닌 문자열. 사용자 토큰(client_id 없음)으로 내부 API를 부르면 여기서 걸린다
 * - sub = client_id (User/Auth가 둘을 같은 값으로 발급)
 * - aud = scope = [inventory] 하나만: Item·Sales용으로 받은 토큰을 Inventory에 쓰지 못하게
 * - iat·exp 필수, iat < exp, 지금 < exp (여유 시간 없이 만료 즉시 거부)
 */
public class ServiceJwtValidator implements OAuth2TokenValidator<Jwt> {

    public static final String CLIENT_ID = "client_id";

    private static final OAuth2Error INVALID = new OAuth2Error(
            OAuth2ErrorCodes.INVALID_TOKEN, "백엔드 서비스 토큰이 올바르지 않습니다.", null);

    private final List<String> target;
    private final Clock clock;

    public ServiceJwtValidator(String audience, Clock clock) {
        this.target = List.of(audience);
        this.clock = clock;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        Object clientId = jwt.getClaims().get(CLIENT_ID);
        boolean valid = clientId instanceof String caller
                && !caller.isBlank()
                && caller.equals(jwt.getClaims().get("sub"))
                && target.equals(jwt.getAudience())
                && target.equals(jwt.getClaims().get("scope"))
                && jwt.getIssuedAt() != null
                && jwt.getExpiresAt() != null
                && jwt.getIssuedAt().isBefore(jwt.getExpiresAt())
                && clock.instant().isBefore(jwt.getExpiresAt());
        return valid ? OAuth2TokenValidatorResult.success() : OAuth2TokenValidatorResult.failure(INVALID);
    }
}
