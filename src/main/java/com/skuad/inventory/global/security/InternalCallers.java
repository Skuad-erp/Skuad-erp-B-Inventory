package com.skuad.inventory.global.security;

import java.util.Set;

import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

/**
 * 내부 API별 허용 호출자(07 게시본 API 목록의 "허용 호출자").
 * 검증된 서비스 토큰의 client_id가 목록에 있어야 통과한다.
 * 토큰이 없으면(익명) 401, 토큰은 맞는데 호출자가 아니면 403이 된다.
 */
public final class InternalCallers {

    private InternalCallers() {
    }

    public static AuthorizationManager<RequestAuthorizationContext> allow(String... clientIds) {
        Set<String> allowed = Set.of(clientIds);
        return (authentication, context) -> new AuthorizationDecision(
                authentication.get() instanceof JwtAuthenticationToken token
                        && allowed.contains(token.getToken().getClaimAsString(ServiceJwtValidator.CLIENT_ID)));
    }
}
