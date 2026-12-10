package com.skuad.inventory.global.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import com.skuad.inventory.global.error.ErrorBody;
import com.skuad.inventory.global.error.ErrorCode;
import com.skuad.inventory.global.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Security 필터에서 거부된 요청(Controller 전)을 공통 응답 JSON으로 돌려준다. User/Auth SecurityExceptionHandler 기준.
 * - 401: /internal/** 는 AUTH_SERVICE_TOKEN_INVALID, 그 밖은 AUTH_ACCESS_TOKEN_INVALID
 *   (토큰 없음 → WWW-Authenticate: Bearer, 토큰이 틀림 → Bearer error="invalid_token")
 * - 403: AUTH_ACCESS_DENIED (허용되지 않은 호출자)
 * 예외 원문·토큰 내용은 응답에 넣지 않는다.
 */
@Component
@RequiredArgsConstructor
public class SecurityExceptionHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

    private static final String BEARER = "Bearer";
    private static final String INVALID_TOKEN = BEARER + " error=\"invalid_token\"";

    private final ObjectMapper objectMapper;

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException exception) throws IOException {
        boolean invalidToken = exception instanceof OAuth2AuthenticationException oauth
                && OAuth2ErrorCodes.INVALID_TOKEN.equals(oauth.getError().getErrorCode());
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, invalidToken ? INVALID_TOKEN : BEARER);
        boolean internal = request.getRequestURI().startsWith(request.getContextPath() + "/internal/");
        write(response, internal ? AuthErrorCode.AUTH_SERVICE_TOKEN_INVALID : AuthErrorCode.AUTH_ACCESS_TOKEN_INVALID);
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException exception) throws IOException {
        write(response, AuthErrorCode.AUTH_ACCESS_DENIED);
    }

    private void write(HttpServletResponse response, ErrorCode errorCode) throws IOException {
        response.setStatus(errorCode.status().value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), ApiResponse.fail(ErrorBody.of(errorCode, null)));
    }
}
