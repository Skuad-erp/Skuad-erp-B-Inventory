package com.skuad.inventory.domain;

import com.skuad.inventory.global.error.ErrorCode;
import org.springframework.http.HttpStatus;

/** Inventory에서 내는 부품 관련 오류 (이름은 Item 서비스와 같은 ITEM_ 접두어) */
public enum ItemErrorCode implements ErrorCode {

    /** 부품 사본에 없는 SKU. details.skus = 없는 SKU 목록 */
    ITEM_NOT_FOUND(HttpStatus.NOT_FOUND, "부품을 찾을 수 없습니다.");

    private final HttpStatus status;
    private final String message;

    ItemErrorCode(HttpStatus status, String message) {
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
