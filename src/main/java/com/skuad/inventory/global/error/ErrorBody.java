package com.skuad.inventory.global.error;

/** 실패 응답의 error: {code, message, details}. details는 없으면 null로 내려간다(생략하지 않음). */
public record ErrorBody(String code, String message, Object details) {

    public static ErrorBody of(ErrorCode errorCode, Object details) {
        return new ErrorBody(errorCode.code(), errorCode.message(), details);
    }
}
