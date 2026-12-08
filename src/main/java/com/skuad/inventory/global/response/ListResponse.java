package com.skuad.inventory.global.response;

import java.util.List;

/** 페이지 없는 전체 목록 data: {items, totalCount}. 예: 분류 목록(IT-API-06). */
public record ListResponse<T>(List<T> items, long totalCount) {

    public static <T> ListResponse<T> of(List<T> items) {
        return new ListResponse<>(items, items.size());
    }
}
