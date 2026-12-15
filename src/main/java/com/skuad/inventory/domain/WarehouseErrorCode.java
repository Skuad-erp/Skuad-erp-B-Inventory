package com.skuad.inventory.domain;

import com.skuad.inventory.global.error.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * 창고·소속 업무 오류. 이름 규칙: 리소스 접두어 + 대문자 스네이크 (11/30 결정).
 * 소속은 창고 마스터로 판정하므로(D-02) TENANCY_ 코드도 여기에 둔다.
 */
public enum WarehouseErrorCode implements ErrorCode {

    WAREHOUSE_NOT_FOUND(HttpStatus.NOT_FOUND, "창고를 찾을 수 없습니다."),
    /** 없는 코드이거나 본사 창고 코드(WH-HQ-*). User/Auth가 받아서 400으로 거절한다 */
    TENANCY_NOT_FOUND(HttpStatus.NOT_FOUND, "소속을 찾을 수 없습니다."),
    /** 비활성 창고·수령 지점에는 입고·출고·도착을 반영하지 않는다(FR-WH-04). details.warehouseCode */
    WAREHOUSE_INACTIVE(HttpStatus.BAD_REQUEST, "비활성 창고입니다."),
    /** 처리 종류에 맞지 않는 창고 유형(D-24). details.warehouseCode·expectedType */
    WAREHOUSE_TYPE_MISMATCH(HttpStatus.BAD_REQUEST, "처리 종류에 맞지 않는 창고 유형입니다."),
    /** 등록 시 이미 있는 창고 코드(FR-WH-01). 동시 등록도 DB 유일 제약 uk_warehouse_code로 같은 오류 */
    WAREHOUSE_CODE_DUPLICATED(HttpStatus.BAD_REQUEST, "이미 사용 중인 창고 코드입니다."),
    /** 화면에서 본 version과 지금 version이 다름(FR-WH-03). details.currentVersion(저장 직전 경합이면 없음). 화면은 최신 상세를 다시 불러온다 */
    WAREHOUSE_VERSION_CONFLICT(HttpStatus.CONFLICT, "다른 사용자가 먼저 수정했습니다. 최신 정보를 다시 불러와 주세요."),
    /** 재고(현재고 1 이상)가 남은 창고 비활성화(FR-WH-04, D-10) */
    WAREHOUSE_HAS_STOCK(HttpStatus.BAD_REQUEST, "재고가 남아 있는 창고는 비활성화할 수 없습니다."),
    /** 마지막 활성 본사 창고, 또는 활성 지점의 담당 창고로 쓰이는 본사 창고 비활성화(D-23). details.reason */
    WAREHOUSE_IN_USE_AS_SUPPLY(HttpStatus.BAD_REQUEST, "지점의 담당 창고로 쓰이고 있어 비활성화할 수 없습니다."),
    /** 도착 대기(SHIPPED) 주문이 있는 지점 비활성화(SO-API-11 hasShippedOrders, DEC-106) */
    WAREHOUSE_HAS_SHIPPED_ORDERS(HttpStatus.BAD_REQUEST, "도착 대기 중인 발주가 있어 비활성화할 수 없습니다."),
    /** 지점 출고 처리 중·결과 미확정, 또는 Sales 확인 실패(공통 결정 8). 잠시 후 다시 시도 */
    WAREHOUSE_DEACTIVATION_PENDING(HttpStatus.CONFLICT, "출고 처리 결과를 확인 중입니다. 잠시 후 다시 시도해 주세요.");

    private final HttpStatus status;
    private final String message;

    WarehouseErrorCode(HttpStatus status, String message) {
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
