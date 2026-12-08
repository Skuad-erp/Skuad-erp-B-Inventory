package com.skuad.inventory.global.response;

import com.skuad.inventory.global.error.ErrorBody;

/**
 * 공통 API 응답 (노션 '공통 API 응답 규격').
 * 성공 {success:true, data, error:null}, 실패 {success:false, data:null, error:{code,message,details}}.
 * data·error는 null이어도 필드를 생략하지 않는다(Jackson 기본 포함 설정 유지).
 */
public record ApiResponse<T>(boolean success, T data, ErrorBody error) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, data, null);
    }

    public static ApiResponse<Void> ok() {
        return new ApiResponse<>(true, null, null);
    }

    public static ApiResponse<Void> fail(ErrorBody error) {
        return new ApiResponse<>(false, null, error);
    }
}
