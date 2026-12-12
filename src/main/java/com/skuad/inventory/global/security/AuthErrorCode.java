package com.skuad.inventory.global.security;

import com.skuad.inventory.global.error.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * 인증·권한 오류. 코드 이름·문구는 User/Auth(ErrorCode)와 맞춘다.
 * - 사용자 API: 401 AUTH_ACCESS_TOKEN_INVALID, 403 AUTH_PASSWORD_CHANGE_REQUIRED(PENDING)·AUTH_ACCESS_DENIED
 * AUTH_SERVICE_TOKEN_INVALID는 내부 API 공통 오류(07 게시본): 서비스 토큰 없음·만료·서명·iss·aud 오류, sub ≠ client_id
 */
public enum AuthErrorCode implements ErrorCode {

    AUTH_ACCESS_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "인증이 필요합니다. 다시 로그인해 주세요."),
    AUTH_SERVICE_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "서비스 인증 정보가 유효하지 않습니다."),
    AUTH_ACCESS_DENIED(HttpStatus.FORBIDDEN, "접근 권한이 없습니다."),
    AUTH_PASSWORD_CHANGE_REQUIRED(HttpStatus.FORBIDDEN, "비밀번호를 변경한 후 이용해 주세요.");

    private final HttpStatus status;
    private final String message;

    AuthErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    @Override
    public HttpStatus status() {
        return status;
    }

    @Override
    public String code() {
        return name();
    }

    @Override
    public String message() {
        return message;
    }
}
