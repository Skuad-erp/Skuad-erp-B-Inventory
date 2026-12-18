package com.skuad.inventory.domain;

import com.skuad.inventory.global.error.ErrorCode;
import org.springframework.http.HttpStatus;

/** 현장 사용 출고 업무 오류 (US-API-01) */
public enum UsageErrorCode implements ErrorCode {

    /** 같은 requestId에 다른 내용(SKU·수량·사유·지점). 처음 요청은 이미 반영됨(DEC-95 D-2). details.original = 처음 요청 요약 */
    STOCK_USAGE_KEY_MISMATCH(HttpStatus.UNPROCESSABLE_CONTENT, "이미 처리된 요청입니다. 새 출고로 다시 입력해 주세요.");

    private final HttpStatus status;
    private final String message;

    UsageErrorCode(HttpStatus status, String message) {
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
