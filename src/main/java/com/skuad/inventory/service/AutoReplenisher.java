package com.skuad.inventory.service;

import java.time.Instant;
import java.util.Set;

import com.skuad.inventory.client.SalesClient;
import com.skuad.inventory.client.SalesClient.ReplenishOutcome;
import com.skuad.inventory.client.SalesClient.ReplenishRequest;
import com.skuad.inventory.domain.ReplenishStatus;
import com.skuad.inventory.domain.StockUsage;
import com.skuad.inventory.repository.StockUsageRepository;
import com.skuad.inventory.repository.WarehouseRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 현장 사용 뒤 자동 발주(SO-API-12) 보내기와 보류 재시도 (FR-US-03, DEC-92·114).
 * - sendNow: 차감 커밋 뒤 같은 요청 안에서 부른다. 결과를 모르면 즉시 1회 더 → 그래도 모르면 보류(PENDING, 5분 뒤)
 * - retryDue: 1분마다 시각이 지난 보류를 1회씩 다시 보낸다(5분 간격, 최대 12회 → 그래도 모르면 확인 필요)
 * 보내는 본문은 늘 사용 기록에서 다시 만든다(같은 usageNo·같은 수량·같은 요청자) → Sales가 usageNo로 멱등이라 재시도가 곧 생성 여부 확인
 * Sales 응답별 처리(DEC-92 B-4):
 * - 200 → CREATED·EXISTING + SO 번호
 * - 부품·창고 업무 오류(ITEM_NOT_FOUND 등) → FAILED(주문 미생성 확정, 재시도 안 함)
 * - 400 VALIDATION_ERROR·REQUEST_INVALID_FORMAT → FAILED, 다만 앞서 결과를 모른 시도가 있었으면 확인 필요(그때 주문이 생겼을 수 있음)
 * - 401(토큰 다시 받아 1회 더 보낸 뒤에도)·403·422·그 밖의 4xx → 확인 필요
 * - 타임아웃·연결 실패·5xx·형식 오류 → 결과 모름(재시도)
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AutoReplenisher {

    /** 주문을 만들 수 없다고 Sales가 확정해 준 업무 오류(같은 조건이면 수동 발주도 거절됨) */
    private static final Set<String> BUSINESS_ERRORS = Set.of(
            "ITEM_NOT_FOUND", "ITEM_INACTIVE", "WAREHOUSE_NOT_FOUND", "WAREHOUSE_INACTIVE", "SO_SUPPLY_WAREHOUSE_INVALID");
    /** Inventory 요청 버그로 거절됨(주문은 안 만들어짐) */
    private static final Set<String> REQUEST_ERRORS = Set.of("VALIDATION_ERROR", "REQUEST_INVALID_FORMAT");
    private static final int RETRY_BATCH = 50;

    private final SalesClient salesClient;
    private final StockUsageRepository stockUsageRepository;
    private final WarehouseRepository warehouseRepository;
    private final TransactionTemplate transactionTemplate;

    /** 차감 커밋 직후: 한 번 보내고, 결과를 모르면 즉시 한 번 더. 그래도 모르면 보류로 남긴다 */
    public void sendNow(Long usageId) {
        ReplenishRequest request = transactionTemplate.execute(status -> requestFor(usageId));
        if (request == null) {
            return;
        }
        ReplenishOutcome outcome = salesClient.autoReplenish(request);
        boolean uncertainBefore = false;
        if (outcome instanceof ReplenishOutcome.Unknown) {
            uncertainBefore = true;
            outcome = salesClient.autoReplenish(request);
        }
        record(usageId, outcome, false, uncertainBefore);
    }

    /** 다음 시도 시각이 지난 보류를 다시 보낸다(1분마다 확인, 행마다 5분 간격) */
    @Scheduled(fixedDelayString = "${inventory.sales.replenish-retry-check-ms:60000}",
            initialDelayString = "${inventory.sales.replenish-retry-check-ms:60000}")
    public void retryDue() {
        for (Long usageId : stockUsageRepository.findDueReplenishIds(Instant.now(), RETRY_BATCH)) {
            try {
                ReplenishRequest request = transactionTemplate.execute(status -> requestFor(usageId));
                if (request != null) {
                    record(usageId, salesClient.autoReplenish(request), true, true);
                }
            } catch (RuntimeException e) {
                log.error("자동 발주 재시도 처리 실패(다음 주기에 다시) usageId={}", usageId, e);
            }
        }
    }

    /** 아직 보류 상태일 때만 본문을 만든다(다른 쪽이 이미 결과를 기록했으면 null) */
    private ReplenishRequest requestFor(Long usageId) {
        StockUsage usage = stockUsageRepository.findById(usageId).orElse(null);
        if (usage == null || !usage.needsReplenish()) {
            return null;
        }
        String warehouseCode = warehouseRepository.findById(usage.getWarehouseId()).orElseThrow().getCode();
        return new ReplenishRequest(usage.getUsageNo(), warehouseCode, usage.getSku(), usage.getReplenishQuantity(),
                new ReplenishRequest.RequestedBy(usage.getActorEmployeeNo(), usage.getActorName()));
    }

    /**
     * 결과를 사용 기록에 남긴다. uncertainBefore = 이 기록 전에 결과를 모른 시도가 있었음(이번 호출 안이나 이전 재시도).
     * 행을 잠그고 읽어, 즉시 보내기와 재시도가 겹쳐도 한쪽씩 기록한다. 주문 번호(Ordered)는 확정된 사실이라
     * 다른 쪽이 먼저 '확인 필요'를 남겼어도 덮어 쓴다. 그 밖의 결과는 아직 보류일 때만 기록한다(PR #37 리뷰)
     */
    private void record(Long usageId, ReplenishOutcome outcome, boolean countRetry, boolean uncertainBefore) {
        transactionTemplate.executeWithoutResult(status -> {
            StockUsage usage = stockUsageRepository.findByIdForUpdate(usageId).orElseThrow();
            Instant now = Instant.now();
            if (outcome instanceof ReplenishOutcome.Ordered ordered) {
                if (usage.needsReplenish() || usage.getReplenishStatus() == ReplenishStatus.CHECK_REQUIRED) {
                    usage.replenished(ordered.soNumber(), ordered.created(), now);
                    stockUsageRepository.save(usage);
                }
                return;
            }
            if (!usage.needsReplenish()) {
                return;
            }
            if (outcome instanceof ReplenishOutcome.Rejected rejected) {
                boolean uncertain = uncertainBefore || usage.getReplenishRetries() > 0 || usage.getReplenishLastError() != null;
                if (BUSINESS_ERRORS.contains(rejected.errorCode())
                        || (REQUEST_ERRORS.contains(rejected.errorCode()) && !uncertain)) {
                    if (REQUEST_ERRORS.contains(rejected.errorCode())) {
                        log.error("자동 발주 요청이 Sales 검증에서 거절됨(Inventory 요청 버그) usageNo={} code={}",
                                usage.getUsageNo(), rejected.errorCode());
                    }
                    usage.replenishFailed(rejected.errorCode(), now);
                } else {
                    log.warn("자동 발주 확인 필요 usageNo={} status={} code={}", usage.getUsageNo(),
                            rejected.httpStatus(), rejected.errorCode());
                    usage.replenishCheckRequired("HTTP " + rejected.httpStatus() + " " + rejected.errorCode(), now);
                }
            } else if (outcome instanceof ReplenishOutcome.Unknown unknown) {
                log.warn("자동 발주 결과 모름(보류 후 재시도) usageNo={}: {}", usage.getUsageNo(), unknown.reason());
                usage.replenishUnknown(unknown.reason(), countRetry, now);
            }
            stockUsageRepository.save(usage);
        });
    }
}
