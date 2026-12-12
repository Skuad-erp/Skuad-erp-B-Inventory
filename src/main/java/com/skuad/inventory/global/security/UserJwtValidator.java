package com.skuad.inventory.global.security;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * 사용자 Access 토큰 전용 클레임 검사. User/Auth 「백엔드 서비스의 사용자 인증 가이드」의 UserJwtValidator 기준
 * (서명·만료·iss는 기본 검사기가 먼저 본다).
 * - client_id가 없어야 한다: 서비스 토큰으로 사용자 API를 부르면 여기서 걸린다
 * - sub(사번 32자)·name(30자)·tenancy_code(20자)는 빈 값이 아닌 문자열, role은 5개 역할 중 하나
 * - status는 PENDING·ACTIVE만(정지 계정 토큰 거부). PENDING은 통과시키고 업무 API 접근 단계에서 403으로 막는다
 * - sid는 0보다 큰 정수, iat·exp 필수·iat < exp
 * - 역할과 소속이 맞아야 한다: 본사 역할은 tenancy_type HQ·tenancy_code HQ, 지점 역할은 tenancy_type BRANCH
 */
public class UserJwtValidator implements OAuth2TokenValidator<Jwt> {

    private static final Set<String> STATUSES = Set.of("PENDING", "ACTIVE");

    private static final OAuth2Error INVALID = new OAuth2Error(
            OAuth2ErrorCodes.INVALID_TOKEN, "Access 토큰이 올바르지 않습니다.", null);

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        Map<String, Object> claims = jwt.getClaims();
        Object role = claims.get("role");
        Object sid = claims.get("sid");

        boolean valid = !claims.containsKey(ServiceJwtValidator.CLIENT_ID)
                && text(claims.get("sub"), 32)
                && text(claims.get("name"), 30)
                && role instanceof String roleName
                && Arrays.stream(UserRole.values()).anyMatch(value -> value.name().equals(roleName))
                && text(claims.get("tenancy_code"), 20)
                && STATUSES.contains(String.valueOf(claims.get("status")))
                && (sid instanceof Long || sid instanceof Integer)
                && ((Number) sid).longValue() > 0
                && jwt.getIssuedAt() != null
                && jwt.getExpiresAt() != null
                && jwt.getIssuedAt().isBefore(jwt.getExpiresAt());

        if (valid) {
            String tenancyType = UserRole.valueOf((String) role).tenancyType();
            valid = tenancyType.equals(claims.get("tenancy_type"))
                    && (tenancyType.equals("BRANCH") || "HQ".equals(claims.get("tenancy_code")));
        }
        return valid ? OAuth2TokenValidatorResult.success() : OAuth2TokenValidatorResult.failure(INVALID);
    }

    private static boolean text(Object value, int maxLength) {
        return value instanceof String text && !text.isBlank() && text.length() <= maxLength;
    }
}
