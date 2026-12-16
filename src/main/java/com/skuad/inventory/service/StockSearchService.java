package com.skuad.inventory.service;

import java.util.List;
import java.util.Map;

import com.skuad.inventory.domain.ItemSnapshot;
import com.skuad.inventory.domain.StockErrorCode;
import com.skuad.inventory.domain.WarehouseErrorCode;
import com.skuad.inventory.dto.StockItemDetailResponse;
import com.skuad.inventory.dto.StockListItemResponse;
import com.skuad.inventory.dto.StockSearchRequest;
import com.skuad.inventory.dto.StockSummaryResponse;
import com.skuad.inventory.global.error.BusinessException;
import com.skuad.inventory.global.response.PageResponse;
import com.skuad.inventory.global.security.LoginUser;
import com.skuad.inventory.global.util.CodeNormalizer;
import com.skuad.inventory.repository.ItemSnapshotRepository;
import com.skuad.inventory.repository.StockSearchRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 재고 화면 IV-01: 목록(ST-API-01)·상단 지표(ST-API-02)·부품별 상세(ST-API-03).
 * 조회 범위(NFR-05): 본사는 모든 창고, 지점은 자기 지점 창고만. 지점이 다른 창고를 직접 고르면 404(존재를 드러내지 않음)
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class StockSearchService {

    /** 부품별 상세의 최근 이동 건수(FR-ST-04) */
    private static final int RECENT_MOVEMENT_COUNT = 5;

    private final StockSearchRepository stockSearchRepository;
    private final ItemSnapshotRepository itemSnapshotRepository;

    /** @param user null이면 dev 프로필(인증 없음) → 본사처럼 전체 */
    public PageResponse<StockListItemResponse> search(StockSearchRequest request, LoginUser user) {
        StockSearchRepository.Page page = stockSearchRepository.search(scope(request.warehouseCodes(), user),
                request.keyword(), request.statuses(), request.sort(), request.direction(), request.pageSize(), request.offset());
        int totalPages = (int) Math.ceil((double) page.totalCount() / request.pageSize());
        return new PageResponse<>(page.rows(), page.totalCount(), totalPages);
    }

    /**
     * ST-API-03 부품별 재고 상세(FR-ST-04): 부품 정보 + 범위 안 창고별 재고(활성 창고) + 최근 이동 5건.
     * 없는 부품은 404 STOCK_NOT_FOUND. 지점은 자기 지점에 이 부품 재고 행이 없으면 404(범위 밖 존재를 숨김),
     * 본사는 재고 행이 하나도 없어도 부품 정보와 빈 목록으로 200 (DEC-110)
     */
    public StockItemDetailResponse getItemDetail(String rawSku, LoginUser user) {
        String sku = CodeNormalizer.normalize(rawSku);
        ItemSnapshot item = itemSnapshotRepository.findById(sku)
                .orElseThrow(() -> new BusinessException(StockErrorCode.STOCK_NOT_FOUND));
        StockSearchRepository.Scope scope = scope(null, user);
        List<StockListItemResponse> rows = stockSearchRepository.findBySku(scope, sku);
        if (rows.isEmpty() && user != null && !user.isHeadquarters()) {
            throw new BusinessException(StockErrorCode.STOCK_NOT_FOUND);
        }
        return StockItemDetailResponse.of(item, rows, stockSearchRepository.findRecentMovements(scope, sku, RECENT_MOVEMENT_COUNT));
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
