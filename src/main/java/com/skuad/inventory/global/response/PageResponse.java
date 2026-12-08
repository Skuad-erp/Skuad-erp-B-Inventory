package com.skuad.inventory.global.response;

import java.util.List;

import org.springframework.data.domain.Page;

/**
 * 페이지 목록 data: {items, totalCount, totalPages}.
 * 데이터 없음 = [], 0, 0. 범위 밖 페이지 = items만 빈 배열, 건수·페이지 수는 유지.
 */
public record PageResponse<T>(List<T> items, long totalCount, int totalPages) {

    public static <T> PageResponse<T> from(Page<T> page) {
        return new PageResponse<>(page.getContent(), page.getTotalElements(), page.getTotalPages());
    }
}
