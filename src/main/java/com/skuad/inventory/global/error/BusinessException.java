package com.skuad.inventory.global.error;

import lombok.Getter;

/** 업무 규칙 위반. GlobalExceptionHandler가 공통 실패 응답으로 바꾼다. */
@Getter
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;
    private final Object details;

    public BusinessException(ErrorCode errorCode) {
        this(errorCode, null);
    }

    public BusinessException(ErrorCode errorCode, Object details) {
        super(errorCode.message());
        this.errorCode = errorCode;
        this.details = details;
    }
}
