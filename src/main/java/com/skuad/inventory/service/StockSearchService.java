package com.skuad.inventory.service;

import java.util.List;
import java.util.Map;

import com.skuad.inventory.domain.WarehouseErrorCode;
import com.skuad.inventory.dto.StockListItemResponse;
import com.skuad.inventory.dto.StockSearchRequest;
import com.skuad.inventory.dto.StockSummaryResponse;
import com.skuad.inventory.global.error.BusinessException;
import com.skuad.inventory.global.response.PageResponse;
import com.skuad.inventory.global.security.LoginUser;
import com.skuad.inventory.repository.StockSearchRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 재고 화면 IV-01: 목록(ST-API-01)·상단 지표(ST-API-02).
 * 조회 범위(NFR-05): 본사는 모든 창고, 지점은 자기 지점 창고만. 지점이 다른 창고를 직접 고르면 404(존재를 드러내지 않음)
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class StockSearchService {

    private final StockSearchRepository stockSearchRepository;

    /** @param user null이면 dev 프로필(인증 없음) → 본사처럼 전체 */
    public PageResponse<StockListItemResponse> search(StockSearchRequest request, LoginUser user) {
        StockSearchRepository.Page page = stockSearchRepository.search(scope(request.warehouseCodes(), user),
                request.keyword(), request.statuses(), request.sort(), request.direction(), request.pageSize(), request.offset());
        int totalPages = (int) Math.ceil((double) page.totalCount() / request.pageSize());
        return new PageResponse<>(page.rows(), page.totalCount(), totalPages);
    }

    /** 상단 지표는 범위 전체 기준(목록의 검색·필터와 무관, FR-ST-03) */
    public StockSummaryResponse summarize(LoginUser user) {
        return stockSearchRepository.summarize(scope(null, user));
    }

    /**
     * 조회할 창고 범위. 소속 제한과 "직접 골랐나"를 따로 둔다(PR #25 리뷰):
     * - 고르지 않음: 활성 창고만(본사는 전체, 지점은 자기 지점 — 폐점한 자기 지점은 안 보임)
     * - 직접 고름: 고른 창고 그대로(비활성도 보임). 지점이 다른 창고를 고르면 404
     */
    private static StockSearchRepository.Scope scope(List<String> requested, LoginUser user) {
        boolean headquarters = (user == null || user.isHeadquarters());
        if (requested == null) {
            return new StockSearchRepository.Scope(headquarters ? null : List.of(user.tenancyCode()), true);
        }
        if (!headquarters) {
            requested.stream().filter(code -> !user.canAccessWarehouse(code)).findFirst().ifPresent(code -> {
                throw new BusinessException(WarehouseErrorCode.WAREHOUSE_NOT_FOUND, Map.of("warehouseCode", code));
            });
        }
        return new StockSearchRepository.Scope(requested, false);
    }
}
