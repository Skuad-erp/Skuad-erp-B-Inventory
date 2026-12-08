package com.skuad.inventory.global.error;

import org.springframework.http.HttpStatus;

/**
 * 오류 코드 공통 모양. 도메인별 enum(예: ItemErrorCode)이 구현한다.
 * 이름 규칙(11/30 결정): 리소스 접두어(ITEM_ 등), 공통 코드는 접두어 없음.
 */
public interface ErrorCode {

    HttpStatus status();

    /** 응답 error.code. 대문자 스네이크 고정 문자열. */
    String code();

    /** 응답 error.message 기본값. 한국어 안내. */
    String message();
}
