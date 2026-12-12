package com.skuad.inventory.global.security;

import java.util.Set;

import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

/**
 * API별 접근 규칙(05 API 목록의 "접근 조건").
 * - 내부 API: 검증된 서비스 토큰의 client_id가 허용 호출자 목록에 있어야 한다
 * - 사용자 API: ACTIVE 계정만(PENDING은 403 AUTH_PASSWORD_CHANGE_REQUIRED), 필요하면 역할도 함께 본다
 * 토큰이 없으면(익명) 401, 토큰은 맞는데 조건이 안 맞으면 403이 된다.
 */
public final class AccessRules {

    private AccessRules() {
    }

    /** 내부 API 허용 호출자 */
    public static AuthorizationManager<RequestAuthorizationContext> callers(String... clientIds) {
        Set<String> allowed = Set.of(clientIds);
        return (authentication, context) -> new AuthorizationDecision(
                authentication.get() instanceof JwtAuthenticationToken token
                        && allowed.contains(token.getToken().getClaimAsString(ServiceJwtValidator.CLIENT_ID)));
    }

    /** 사용자 API: 역할 상관없이 ACTIVE 계정 전원 */
    public static AuthorizationManager<RequestAuthorizationContext> activeUser() {
        return (authentication, context) -> new AuthorizationDecision(
                authentication.get() instanceof JwtAuthenticationToken token
                        && "ACTIVE".equals(token.getToken().getClaimAsString("status")));
    }

    /** 사용자 API: ACTIVE 계정 중 지정 역할만 */
    public static AuthorizationManager<RequestAuthorizationContext> activeRoles(String... roles) {
        return AuthorizationManagers.allOf(activeUser(), AuthorityAuthorizationManager.hasAnyRole(roles));
    }
}
