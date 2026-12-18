package com.skuad.inventory.domain;

import com.skuad.inventory.global.error.ErrorCode;
import org.springframework.http.HttpStatus;

/** 재고 조정 업무 오류 (AD-API-01·02) */
public enum AdjustmentErrorCode implements ErrorCode {

    /** 감소 조정 결과가 음수(FR-AD-02). 재고·조정 기록·이력 모두 그대로. details.currentQuantity = 지금 현재고 */
    ADJUSTMENT_NEGATIVE_RESULT(HttpStatus.BAD_REQUEST, "조정 결과가 0보다 작아 저장할 수 없습니다."),
    /** 없는 조정번호(AD-API-02) */
    ADJUSTMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "조정 기록을 찾을 수 없습니다.");

    private final HttpStatus status;
    private final String message;

    AdjustmentErrorCode(HttpStatus status, String message) {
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
