package com.skuad.inventory.domain;

import com.skuad.inventory.global.error.ErrorCode;
import org.springframework.http.HttpStatus;

/** 재고·재고 변경 업무 오류. 다른 서비스가 받아서 분기하는 코드(07 게시본 공통 오류) */
public enum StockErrorCode implements ErrorCode {

    /** 재고 부족으로 전체 거부. 재고는 바뀌지 않는다. details.lines = 부족 라인 */
    STOCK_INSUFFICIENT(HttpStatus.CONFLICT, "재고가 부족합니다."),
    /** 같은 (주문번호, 처리 종류)가 다른 내용으로 이미 반영됨. 이번 요청은 미반영, 처음 요청은 반영된 상태 */
    STOCK_CHANGE_KEY_MISMATCH(HttpStatus.UNPROCESSABLE_CONTENT, "같은 주문의 같은 처리가 다른 내용으로 이미 반영되었습니다."),
    /** 부품별 재고 상세(ST-API-03)에서 없는 부품·조회 범위 밖, 안전재고 수정(ST-API-05)에서 재고 행 없음 (12/16 DEC-110) */
    STOCK_NOT_FOUND(HttpStatus.NOT_FOUND, "재고 정보를 찾을 수 없습니다."),
    /** 재고 조정(AD-API-01) 동시 충돌: 화면에서 본 version과 지금 재고가 다름(FR-AD-04). details = 지금 currentQuantity·version(행이 없으면 0·null) */
    STOCK_VERSION_CONFLICT(HttpStatus.CONFLICT, "다른 사용자가 먼저 조정했습니다. 현재 재고를 확인한 뒤 다시 저장해 주세요."),
    /** 반영 막기(IV-API-08)를 거친 키의 재고 변경(IV-API-01). 재고는 바뀌지 않음(미반영 확정). details = orderNo·changeType·voidedAt */
    STOCK_CHANGE_VOIDED(HttpStatus.CONFLICT, "반영을 막은 주문입니다. 재고는 바뀌지 않았습니다.");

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
