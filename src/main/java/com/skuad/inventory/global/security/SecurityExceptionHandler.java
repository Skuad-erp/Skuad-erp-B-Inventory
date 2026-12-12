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
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Security 필터에서 거부된 요청(Controller 전)을 공통 응답 JSON으로 돌려준다. User/Auth SecurityExceptionHandler 기준.
 * 사용자 API는 commence·handle, 내부 API는 commenceServiceToken·handleServiceAccessDenied를 쓴다.
 * 토큰이 없으면 WWW-Authenticate: Bearer, 토큰이 틀리면 Bearer error="invalid_token". 예외 원문·토큰 내용은 응답에 넣지 않는다.
 */
@Component
@RequiredArgsConstructor
public class SecurityExceptionHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

    private static final String BEARER = "Bearer";
    private static final String INVALID_TOKEN = BEARER + " error=\"invalid_token\"";

    private final ObjectMapper objectMapper;

    /** 사용자 API 401 */
    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException exception) throws IOException {
        writeAuthenticationError(response, exception, AuthErrorCode.AUTH_ACCESS_TOKEN_INVALID);
    }

    /** 내부 API 401 */
    public void commenceServiceToken(HttpServletRequest request, HttpServletResponse response,
                                     AuthenticationException exception) throws IOException {
        writeAuthenticationError(response, exception, AuthErrorCode.AUTH_SERVICE_TOKEN_INVALID);
    }

    /** 사용자 API 403: 비밀번호 변경 전(PENDING) 계정과 권한 부족을 다른 코드로 */
    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException exception) throws IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        boolean pending = authentication instanceof JwtAuthenticationToken token
                && "PENDING".equals(token.getToken().getClaimAsString("status"));
        write(response, pending ? AuthErrorCode.AUTH_PASSWORD_CHANGE_REQUIRED : AuthErrorCode.AUTH_ACCESS_DENIED);
    }

    /** 내부 API 403: 허용되지 않은 호출자 */
    public void handleServiceAccessDenied(HttpServletRequest request, HttpServletResponse response,
                                          AccessDeniedException exception) throws IOException {
        write(response, AuthErrorCode.AUTH_ACCESS_DENIED);
    }

    private void writeAuthenticationError(HttpServletResponse response, AuthenticationException exception,
                                          ErrorCode errorCode) throws IOException {
        boolean invalidToken = exception instanceof OAuth2AuthenticationException oauth
                && OAuth2ErrorCodes.INVALID_TOKEN.equals(oauth.getError().getErrorCode());
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, invalidToken ? INVALID_TOKEN : BEARER);
        write(response, errorCode);
    }

    private void write(HttpServletResponse response, ErrorCode errorCode) throws IOException {
        response.setStatus(errorCode.status().value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), ApiResponse.fail(ErrorBody.of(errorCode, null)));
    }
}
