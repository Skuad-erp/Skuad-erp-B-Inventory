package com.skuad.inventory.service;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.skuad.inventory.client.ItemClient;
import com.skuad.inventory.client.ItemClient.ItemData;
import com.skuad.inventory.domain.AdjustReason;
import com.skuad.inventory.domain.AdjustType;
import com.skuad.inventory.domain.AdjustmentErrorCode;
import com.skuad.inventory.domain.ItemErrorCode;
import com.skuad.inventory.domain.ItemSnapshot;
import com.skuad.inventory.domain.Stock;
import com.skuad.inventory.domain.StockAdjustment;
import com.skuad.inventory.domain.StockErrorCode;
import com.skuad.inventory.domain.StockMovement;
import com.skuad.inventory.domain.Warehouse;
import com.skuad.inventory.domain.WarehouseErrorCode;
import com.skuad.inventory.dto.StockAdjustmentDetailResponse;
import com.skuad.inventory.dto.StockAdjustmentRequest;
import com.skuad.inventory.dto.StockAdjustmentResponse;
import com.skuad.inventory.dto.StocktakeMatchRateRequest;
import com.skuad.inventory.dto.StocktakeMatchRateResponse;
import com.skuad.inventory.global.error.BusinessException;
import com.skuad.inventory.global.error.CommonErrorCode;
import com.skuad.inventory.global.security.LoginUser;
import com.skuad.inventory.global.util.CodeNormalizer;
import com.skuad.inventory.repository.AdjustmentJdbcRepository;
import com.skuad.inventory.repository.AdjustmentJdbcRepository.StocktakeCounts;
import com.skuad.inventory.repository.ItemSnapshotRepository;
import com.skuad.inventory.repository.StockAdjustmentRepository;
import com.skuad.inventory.repository.StockMovementRepository;
import com.skuad.inventory.repository.StockRepository;
import com.skuad.inventory.repository.WarehouseRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 재고 직접 조정 (AD-API-01~03, FR-AD-01~05). 권한(ADMIN·HQ_MANAGER)은 SecurityConfig.
 * 조정 순서: 요청 검사 → Item 원본으로 부품 활성 확인(잠금 전, DEC-115) → 한 트랜잭션에서
 * 창고 공유 잠금·활성 확인 → 재고 행 잠금과 version 비교 → 계산(음수면 400) → 조정번호·조정 기록 → 재고 반영 → (변동이 있으면) 이동 원장
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StockAdjustmentService {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    /** dev 프로필(토큰 없음)에서 조정 기록·원장에 남길 실행자 */
    private static final String DEV_ACTOR_EMPLOYEE_NO = "DEV";
    private static final String DEV_ACTOR_NAME = "개발 사용자";

    private final TransactionTemplate transactionTemplate;
    private final ItemClient itemClient;
    private final ItemSnapshotService itemSnapshotService;
    private final WarehouseRepository warehouseRepository;
    private final ItemSnapshotRepository itemSnapshotRepository;
    private final StockRepository stockRepository;
    private final StockAdjustmentRepository stockAdjustmentRepository;
    private final StockMovementRepository stockMovementRepository;
    private final AdjustmentJdbcRepository adjustmentJdbcRepository;

    /** AD-API-01 재고 직접 조정. Item 호출을 트랜잭션·잠금 밖에서 하려고 이 메서드는 트랜잭션 없이 시작하고, 반영만 TransactionTemplate으로 묶는다 */
    public StockAdjustmentResponse adjust(StockAdjustmentRequest request, LoginUser user) {
        Command command = Command.from(request, user);
        ItemData item = activeItem(command.sku());
        return transactionTemplate.execute(status -> apply(command, item));
    }

    /** AD-API-02 조정 결과 조회 */
    @Transactional(readOnly = true)
    public StockAdjustmentDetailResponse getDetail(String rawAdjustmentNo) {
        String adjustmentNo = (rawAdjustmentNo == null) ? "" : rawAdjustmentNo.strip().toUpperCase(Locale.ROOT);
        StockAdjustment adjustment = stockAdjustmentRepository.findByAdjustmentNo(adjustmentNo)
                .orElseThrow(() -> new BusinessException(AdjustmentErrorCode.ADJUSTMENT_NOT_FOUND));
        Warehouse warehouse = warehouseRepository.findById(adjustment.getWarehouseId()).orElseThrow();
        String itemName = itemSnapshotRepository.findById(adjustment.getSku()).map(ItemSnapshot::getName).orElse(null);
        return new StockAdjustmentDetailResponse(adjustment.getAdjustmentNo(), adjustment.getSku(), itemName,
                warehouse.getCode(), warehouse.getName(), adjustment.getAdjustType(), adjustment.getRequestedQuantity(),
                adjustment.getBeforeQuantity(), adjustment.getAfterQuantity(), adjustment.delta(), adjustment.getReason(),
                adjustment.getMemo(), adjustment.isStocktakeMatched(), adjustment.getActorEmployeeNo(),
                adjustment.getActorName(), adjustment.getCreatedAt().atZone(SEOUL).toOffsetDateTime());
    }

    /** AD-API-03 실재고 일치율. 기간은 서울 날짜 [시작일 00:00, 종료일 + 1 00:00) */
    @Transactional(readOnly = true)
    public StocktakeMatchRateResponse matchRate(StocktakeMatchRateRequest request) {
        LocalDate from = (request.startDate() == null) ? null : parse("startDate", request.startDate());
        LocalDate to = (request.endDate() == null) ? null : parse("endDate", request.endDate());
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessException(CommonErrorCode.VALIDATION_ERROR, Map.of("endDate", "시작일보다 빠를 수 없습니다."));
        }
        StocktakeCounts counts = adjustmentJdbcRepository.countStocktakes(
                (from == null) ? null : from.atStartOfDay(SEOUL).toInstant(),
                (to == null) ? null : to.plusDays(1).atStartOfDay(SEOUL).toInstant());
        Double rate = (counts.stocktakeCount() == 0) ? null
                : Math.round(counts.matchedCount() * 1000.0 / counts.stocktakeCount()) / 10.0;
        return new StocktakeMatchRateResponse(request.startDate(), request.endDate(), counts.stocktakeCount(),
                counts.matchedCount(), rate);
    }

    /** Item 원본(IT-API-08)으로 부품 활성 확인(FR-AD-01). 없으면 404, 비활성이면 400, Item을 부를 수 없으면 503(조정 안 함) */
    private ItemData activeItem(String sku) {
        List<ItemData> found;
        try {
            found = itemClient.lookup(List.of(sku));
        } catch (ItemClient.ItemUnavailableException e) {
            log.warn("재고 조정 거절: Item 원본을 확인할 수 없음 sku={}", sku, e);
            throw new BusinessException(ItemErrorCode.ITEM_SERVICE_UNAVAILABLE);
        }
        ItemData item = found.stream().filter(data -> data.sku().equals(sku)).findFirst()
                .orElseThrow(() -> new BusinessException(ItemErrorCode.ITEM_NOT_FOUND, Map.of("sku", sku)));
        if (!item.active()) {
            throw new BusinessException(ItemErrorCode.ITEM_INACTIVE, Map.of("sku", sku));
        }
        return item;
    }

    private StockAdjustmentResponse apply(Command command, ItemData item) {
        Warehouse warehouse = activeWarehouse(command.warehouseCode());
        itemSnapshotService.save(item);   // 받은 원본으로 사본도 맞춘다(사본에 없던 SKU면 여기서 생겨 재고 행을 만들 수 있다)

        Stock stock = lockedStock(warehouse.getId(), command);
        int before = stock.getCurrentQuantity();
        int after = switch (command.adjustType()) {
            case INCREASE -> increased(before, command.quantity());
            case DECREASE -> before - command.quantity();
            case STOCKTAKE -> command.quantity();
        };
        if (after < 0) {
            throw new BusinessException(AdjustmentErrorCode.ADJUSTMENT_NEGATIVE_RESULT, Map.of("currentQuantity", before));
        }

        String adjustmentNo = adjustmentNumber();
        StockAdjustment adjustment = stockAdjustmentRepository.save(StockAdjustment.create(adjustmentNo, warehouse.getId(),
                command.sku(), command.adjustType(), command.quantity(), before, after, command.reason(), command.memo(),
                command.actorEmployeeNo(), command.actorName()));
        long version = stock.getVersion();
        if (stockRepository.applyAdjustment(stock.getId(), version, after, adjustment.getCreatedAt()) != 1) {
            throw new IllegalStateException("잠근 재고 행의 version이 바뀌었습니다: " + stock.getId());
        }
        if (after != before) {
            stockMovementRepository.save(StockMovement.ofAdjustment(adjustment));
        }
        return new StockAdjustmentResponse(adjustmentNo, command.sku(), warehouse.getCode(), command.adjustType(), before,
                after, after - before, version + 1);
    }

    /** 창고 공유 잠금(재고 변경과 같음, ERD 5.1): 조정끼리는 막지 않고, 그 창고의 비활성화와는 순서가 정해진다 */
    private Warehouse activeWarehouse(String code) {
        Warehouse warehouse = warehouseRepository.findByCodeForShare(code).orElseThrow(() ->
                new BusinessException(WarehouseErrorCode.WAREHOUSE_NOT_FOUND, Map.of("warehouseCode", code)));
        if (!warehouse.isActive()) {
            throw new BusinessException(WarehouseErrorCode.WAREHOUSE_INACTIVE, Map.of("warehouseCode", code));
        }
        return warehouse;
    }

    /**
     * 재고 행을 잠그고 화면이 본 version과 맞는지 본다(FR-AD-04).
     * - version null: 행이 없을 때만 허용 → 새로 만든다. 동시에 같은 행을 만들면 유일 제약 때문에 한쪽만 만들고 뒤 요청은 409
     * - version 값: 행이 있고 version이 같아야 한다. 다르거나 행이 없으면 409 + 지금 재고
     */
    private Stock lockedStock(Long warehouseId, Command command) {
        if (command.version() == null) {
            if (stockRepository.insertIfAbsent(warehouseId, command.sku()) == 0) {
                throw versionConflict(stockRepository.findByWarehouseIdAndSku(warehouseId, command.sku()).orElse(null));
            }
            return stockRepository.findForUpdate(warehouseId, List.of(command.sku())).get(0);
        }
        Stock stock = stockRepository.findForUpdate(warehouseId, List.of(command.sku())).stream().findFirst().orElse(null);
        if (stock == null || stock.getVersion() != command.version()) {
            throw versionConflict(stock);
        }
        return stock;
    }

    private static BusinessException versionConflict(Stock current) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("currentQuantity", (current == null) ? 0 : current.getCurrentQuantity());
        details.put("version", (current == null) ? null : current.getVersion());
        return new BusinessException(StockErrorCode.STOCK_VERSION_CONFLICT, details);
    }

    private static int increased(int before, int quantity) {
        try {
            return Math.addExact(before, quantity);
        } catch (ArithmeticException e) {
            throw new BusinessException(CommonErrorCode.VALIDATION_ERROR,
                    Map.of("quantity", "처리 후 현재고가 최대치(" + Integer.MAX_VALUE + ")를 넘습니다."));
        }
    }

    /** ADJ-YYYY-NNNN (D-13, 서울 기준 연도). 4자리를 넘으면 그대로 늘어난다(DB 제약 [0-9]{4,}) */
    private String adjustmentNumber() {
        int year = LocalDate.now(SEOUL).getYear();
        return "ADJ-%d-%04d".formatted(year, adjustmentJdbcRepository.nextNumber(year));
    }

    private static LocalDate parse(String field, String value) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeException e) {
            throw new BusinessException(CommonErrorCode.VALIDATION_ERROR, Map.of(field, "존재하지 않는 날짜입니다."));
        }
    }

    /** 정규화·검증을 마친 조정 요청 */
    private record Command(String sku, String warehouseCode, AdjustType adjustType, int quantity, AdjustReason reason,
                           String memo, Long version, String actorEmployeeNo, String actorName) {

        /** 칸 하나만 보면 되는 검사는 DTO에서 끝났다. 여기서는 칸끼리 엮인 규칙과 SKU 형식을 본다(모두 모아 한 번에 400) */
        static Command from(StockAdjustmentRequest request, LoginUser user) {
            String sku = CodeNormalizer.normalize(request.sku());
            AdjustType type = AdjustType.valueOf(request.adjustType());
            AdjustReason reason = AdjustReason.valueOf(request.reason());
            String memo = (request.memo() == null || request.memo().isBlank()) ? null : request.memo().strip();

            Map<String, String> errors = new LinkedHashMap<>();
            if (!CodeNormalizer.isValidSku(sku)) {
                errors.put("sku", "형식이 올바르지 않은 SKU입니다.");
            }
            if (type != AdjustType.STOCKTAKE && request.quantity() < 1) {
                errors.put("quantity", "증가·감소 수량은 1 이상이어야 합니다.");
            }
            if (reason == AdjustReason.OTHER && memo == null) {
                errors.put("memo", "사유가 기타면 메모를 입력해 주세요.");
            }
            if (!errors.isEmpty()) {
                throw new BusinessException(CommonErrorCode.VALIDATION_ERROR, errors);
            }
            String actorEmployeeNo = (user == null) ? DEV_ACTOR_EMPLOYEE_NO : user.employeeNumber();
            String actorName = (user == null) ? DEV_ACTOR_NAME : user.name();
            return new Command(sku, CodeNormalizer.normalize(request.warehouseCode()), type, request.quantity(), reason,
                    memo, request.version(), actorEmployeeNo, actorName);
        }
    }
}
