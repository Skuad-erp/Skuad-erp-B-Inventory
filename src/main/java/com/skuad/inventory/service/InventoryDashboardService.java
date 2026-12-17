package com.skuad.inventory.service;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;

import com.skuad.inventory.dto.InventoryDashboardResponse;
import com.skuad.inventory.dto.StockSummaryResponse;
import com.skuad.inventory.repository.MovementSearchRepository;
import com.skuad.inventory.repository.StockSearchRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 본사 대시보드 재고 지표 (KP-API-01, FR-KP-01) — 웹 DA-01. 본사 역할만(SecurityConfig).
 * 카드 숫자는 재고 화면 상단 지표(ST-API-02)를 본사 범위(활성 창고 전체)로 계산한 것과 같다. 여기에 최근 7일 일별 활동을 더한다
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class InventoryDashboardService {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final int CHART_DAYS = 7;

    private final StockSearchRepository stockSearchRepository;
    private final MovementSearchRepository movementSearchRepository;

    public InventoryDashboardResponse getDashboard() {
        OffsetDateTime asOf = OffsetDateTime.now(SEOUL);
        StockSummaryResponse counts = stockSearchRepository.summarize(new StockSearchRepository.Scope(null, true));
        LocalDate today = asOf.toLocalDate();
        return new InventoryDashboardResponse(counts.shortageCount(), counts.outOfStockCount(), counts.recentAdjustmentCount(),
                movementSearchRepository.dailyActivity(today.minusDays(CHART_DAYS - 1), today), asOf);
    }
}
