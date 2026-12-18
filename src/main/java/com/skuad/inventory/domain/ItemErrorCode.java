package com.skuad.inventory.domain;

import com.skuad.inventory.global.error.ErrorCode;
import org.springframework.http.HttpStatus;

/** Inventory에서 내는 부품 관련 오류 (이름은 Item 서비스와 같은 ITEM_ 접두어) */
public enum ItemErrorCode implements ErrorCode {

    /** 사본에도 Item 원본에도 없는 SKU. details.skus = 없는 SKU 목록 */
    ITEM_NOT_FOUND(HttpStatus.NOT_FOUND, "부품을 찾을 수 없습니다."),
    /** 사본에 없는 SKU를 Item 원본에서 채우려 했는데 Item을 부를 수 없음. 재고는 바뀌지 않음, 같은 요청으로 재시도(07 게시본) */
    ITEM_SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "부품 정보를 확인할 수 없습니다. 잠시 후 다시 시도해 주세요."),
    /** Item 원본에서 비활성인 부품은 재고 조정·현장 사용 출고 대상이 아님(FR-IT-06·FR-AD-01·FR-US-01). details.sku */
    ITEM_INACTIVE(HttpStatus.BAD_REQUEST, "비활성 부품은 조정하거나 출고할 수 없습니다.");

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
