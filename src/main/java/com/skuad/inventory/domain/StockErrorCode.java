package com.skuad.inventory.domain;

import com.skuad.inventory.global.error.ErrorCode;
import org.springframework.http.HttpStatus;

/** 재고·재고 변경 업무 오류. 다른 서비스가 받아서 분기하는 코드(07 게시본 공통 오류) */
public enum StockErrorCode implements ErrorCode {

    /** 재고 부족으로 전체 거부. 재고는 바뀌지 않는다. details.lines = 부족 라인 */
    STOCK_INSUFFICIENT(HttpStatus.CONFLICT, "재고가 부족합니다."),
    /** 같은 (주문번호, 처리 종류)가 다른 내용으로 이미 반영됨. 이번 요청은 미반영, 처음 요청은 반영된 상태 */
    STOCK_CHANGE_KEY_MISMATCH(HttpStatus.UNPROCESSABLE_CONTENT, "같은 주문의 같은 처리가 다른 내용으로 이미 반영되었습니다.");

    private final HttpStatus status;
    private final String message;

    StockErrorCode(HttpStatus status, String message) {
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
