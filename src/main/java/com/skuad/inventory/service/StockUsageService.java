package com.skuad.inventory.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.skuad.inventory.client.ItemClient;
import com.skuad.inventory.client.ItemClient.ItemData;
import com.skuad.inventory.domain.ItemErrorCode;
import com.skuad.inventory.domain.Stock;
import com.skuad.inventory.domain.StockErrorCode;
import com.skuad.inventory.domain.StockMovement;
import com.skuad.inventory.domain.StockUsage;
import com.skuad.inventory.domain.UsageErrorCode;
import com.skuad.inventory.domain.UsageReason;
import com.skuad.inventory.domain.Warehouse;
import com.skuad.inventory.domain.WarehouseErrorCode;
import com.skuad.inventory.domain.WarehouseType;
import com.skuad.inventory.dto.StockShortage;
import com.skuad.inventory.dto.StockUsageRequest;
import com.skuad.inventory.dto.StockUsageResponse;
import com.skuad.inventory.global.error.BusinessException;
import com.skuad.inventory.global.error.CommonErrorCode;
import com.skuad.inventory.global.security.LoginUser;
import com.skuad.inventory.global.security.UserRole;
import com.skuad.inventory.global.util.CodeNormalizer;
import com.skuad.inventory.repository.StockMovementRepository;
import com.skuad.inventory.repository.StockRepository;
import com.skuad.inventory.repository.StockUsageRepository;
import com.skuad.inventory.repository.UsageJdbcRepository;
import com.skuad.inventory.repository.WarehouseRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 현장 사용 출고 (US-API-01, FR-US-01~03, DEC-91·95·96·114). 지점 사용자가 자기 지점 창고 재고를 줄이고,
 * 처리 후 현재고가 적용 안전재고보다 적으면 Sales에 자동 발주(SO-API-12)를 요청한다.
 * 순서: 요청 검사 → 같은 requestId가 이미 있으면 그 결과(재고 안 줄임) → Item 원본으로 부품 활성 확인(잠금 전) →
 * 한 트랜잭션에서 requestId 잠금·지점 창고 공유 잠금·재고 행 잠금 → 부족하면 409 → 차감·번호·사용 기록·FIELD_USE 원장 →
 * 커밋 뒤 자동 발주(AutoReplenisher). 자동 발주가 실패해도 출고는 완료다(FR-US-03)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StockUsageService {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    /** dev 프로필(토큰 없음)에서 쓰는 시연 계정(요구사항 시드 예시: BR002 정민수, 강남 지점 직원) */
    static final LoginUser DEV_USER = new LoginUser("BR002", "정민수", UserRole.BRANCH_STAFF, "WH-BR-001");

    private final TransactionTemplate transactionTemplate;
    private final ItemClient itemClient;
    private final ItemSnapshotService itemSnapshotService;
    private final WarehouseRepository warehouseRepository;
    private final StockRepository stockRepository;
    private final StockMovementRepository stockMovementRepository;
    private final StockUsageRepository stockUsageRepository;
    private final UsageJdbcRepository usageJdbcRepository;
    private final AutoReplenisher autoReplenisher;

    /** US-API-01 현장 사용 출고. Item 호출·자동 발주 호출을 트랜잭션 밖에서 하려고 이 메서드는 트랜잭션 없이 시작한다 */
    public StockUsageResponse register(StockUsageRequest request, LoginUser loginUser) {
        Command command = Command.from(request, (loginUser == null) ? DEV_USER : loginUser);
        StockUsage existing = stockUsageRepository.findByRequestId(command.requestId()).orElse(null);
        if (existing != null) {
            return replay(command, existing);   // 재요청: Item을 다시 부르지 않고 처음 결과(503으로 바뀌지 않게)
        }
        ItemData item = activeItem(command.sku());
        Applied applied = transactionTemplate.execute(status -> apply(command, item));
        if (applied.replayed()) {
            return replay(command, applied.usage());
        }
        if (applied.usage().needsReplenish()) {
            autoReplenisher.sendNow(applied.usage().getId());   // 커밋 뒤, 같은 요청 안에서(DEC-92 B-2)
        }
        StockUsage latest = stockUsageRepository.findById(applied.usage().getId()).orElseThrow();
        return StockUsageResponse.of(latest, command.warehouseCode());
    }

    private record Applied(StockUsage usage, boolean replayed) {
    }

    private Applied apply(Command command, ItemData item) {
        usageJdbcRepository.lockRequest(command.requestId());
        StockUsage existing = stockUsageRepository.findByRequestId(command.requestId()).orElse(null);
        if (existing != null) {
            return new Applied(existing, true);   // 같은 requestId가 동시에 들어와 앞 요청이 먼저 끝남
        }
        Warehouse warehouse = branchWarehouse(command.warehouseCode());
        itemSnapshotService.save(item);   // 받은 원본으로 사본도 맞춘다(사본에 없던 SKU도 여기서 생김)

        Stock stock = stockRepository.findForUpdate(warehouse.getId(), List.of(command.sku())).stream().findFirst().orElse(null);
        int current = (stock == null) ? 0 : stock.getCurrentQuantity();
        if (current < command.quantity()) {   // 재고 행이 없으면 0으로 본다(FR-IF-02). 동시에 먼저 꺼낸 경우도 여기서
            throw new BusinessException(StockErrorCode.STOCK_INSUFFICIENT,
                    Map.of("lines", List.of(new StockShortage(1, command.sku(), command.quantity(), current))));
        }
        int safetyStock = stock.appliedSafetyStock(item.defaultSafetyStock());
        stock.decrease(command.quantity());

        StockUsage usage = stockUsageRepository.save(StockUsage.create(usageNumber(), command.requestId(), warehouse.getId(),
                command.sku(), command.quantity(), command.reason(), command.memo(), current, safetyStock,
                command.actorEmployeeNo(), command.actorName(), Instant.now()));
        stockMovementRepository.save(StockMovement.ofUsage(usage));
        return new Applied(usage, false);
    }

    /**
     * 같은 requestId: 내용이 같으면 처음 결과(자동 발주만 지금 상태), 다르면 422.
     * 다른 지점의 기록이면 처음 요청 내용을 보여 주지 않고 422만(다른 지점 출고 정보가 새지 않게, PR #37 리뷰)
     */
    private StockUsageResponse replay(Command command, StockUsage original) {
        Warehouse warehouse = warehouseRepository.findById(original.getWarehouseId()).orElseThrow();
        if (!warehouse.getCode().equals(command.warehouseCode())) {
            throw new BusinessException(UsageErrorCode.STOCK_USAGE_KEY_MISMATCH);
        }
        boolean same = original.getSku().equals(command.sku()) && original.getQuantity() == command.quantity()
                && original.getReason() == command.reason() && Objects.equals(original.getMemo(), command.memo());
        if (!same) {
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("usageNo", original.getUsageNo());
            summary.put("sku", original.getSku());
            summary.put("quantity", original.getQuantity());
            summary.put("reason", original.getReason());
            summary.put("createdAt", original.getCreatedAt().atZone(SEOUL).toOffsetDateTime());
            throw new BusinessException(UsageErrorCode.STOCK_USAGE_KEY_MISMATCH, Map.of("original", summary));
        }
        return StockUsageResponse.of(original, warehouse.getCode());
    }

    /** Item 원본(IT-API-08)으로 부품 활성 확인. 없으면 404, 비활성이면 400, Item을 부를 수 없으면 503(출고 안 함, 같은 requestId로 재시도) */
    private ItemData activeItem(String sku) {
        List<ItemData> found;
        try {
            found = itemClient.lookup(List.of(sku));
        } catch (ItemClient.ItemUnavailableException e) {
            log.warn("현장 사용 출고 거절: Item 원본을 확인할 수 없음 sku={}", sku, e);
            throw new BusinessException(ItemErrorCode.ITEM_SERVICE_UNAVAILABLE);
        }
        ItemData item = found.stream().filter(data -> data.sku().equals(sku)).findFirst()
                .orElseThrow(() -> new BusinessException(ItemErrorCode.ITEM_NOT_FOUND, Map.of("sku", sku)));
        if (!item.active()) {
            throw new BusinessException(ItemErrorCode.ITEM_INACTIVE, Map.of("sku", sku));
        }
        return item;
    }

    /** 로그인 사용자의 지점 창고(공유 잠금, 재고 변경과 같음). 비활성이면 400 WAREHOUSE_INACTIVE(FR-WH-04) */
    private Warehouse branchWarehouse(String code) {
        Warehouse warehouse = warehouseRepository.findByCodeForShare(code)
                .filter(found -> found.getType() == WarehouseType.BRANCH)
                .orElseThrow(() -> new BusinessException(WarehouseErrorCode.WAREHOUSE_NOT_FOUND, Map.of("warehouseCode", code)));
        if (!warehouse.isActive()) {
            throw new BusinessException(WarehouseErrorCode.WAREHOUSE_INACTIVE, Map.of("warehouseCode", code));
        }
        return warehouse;
    }

    /** USE-YYYY-NNNN (서울 기준 연도). Sales SO-API-12는 4자리만 받는다 */
    private String usageNumber() {
        int year = LocalDate.now(SEOUL).getYear();
        return "USE-%d-%04d".formatted(year, usageJdbcRepository.nextNumber(year));
    }

    /** 정규화·검증을 마친 요청. 창고·실행자는 로그인 토큰에서(DEC-114) */
    private record Command(UUID requestId, String sku, int quantity, UsageReason reason, String memo,
                           String warehouseCode, String actorEmployeeNo, String actorName) {

        static Command from(StockUsageRequest request, LoginUser user) {
            String sku = CodeNormalizer.normalize(request.sku());
            UsageReason reason = UsageReason.valueOf(request.reason());
            String memo = (request.memo() == null || request.memo().isBlank()) ? null : request.memo().strip();
            Map<String, String> errors = new LinkedHashMap<>();
            if (!CodeNormalizer.isValidSku(sku)) {
                errors.put("sku", "형식이 올바르지 않은 SKU입니다.");
            }
            if (reason == UsageReason.OTHER && memo == null) {
                errors.put("memo", "사유가 기타면 메모를 입력해 주세요.");
            }
            if (!errors.isEmpty()) {
                throw new BusinessException(CommonErrorCode.VALIDATION_ERROR, errors);
            }
            return new Command(UUID.fromString(request.requestId()), sku, request.quantity(), reason, memo,
                    user.tenancyCode(), user.employeeNumber(), user.name());
        }
    }
}
