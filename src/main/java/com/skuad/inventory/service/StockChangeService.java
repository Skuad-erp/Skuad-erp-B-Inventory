package com.skuad.inventory.service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.skuad.inventory.domain.ItemSnapshot;
import com.skuad.inventory.domain.Stock;
import com.skuad.inventory.domain.StockChange;
import com.skuad.inventory.domain.StockChangeLine;
import com.skuad.inventory.domain.StockChangeType;
import com.skuad.inventory.domain.StockErrorCode;
import com.skuad.inventory.domain.StockMovement;
import com.skuad.inventory.domain.Warehouse;
import com.skuad.inventory.domain.WarehouseErrorCode;
import com.skuad.inventory.domain.WarehouseType;
import com.skuad.inventory.dto.StockChangeRequest;
import com.skuad.inventory.dto.StockChangeResponse;
import com.skuad.inventory.dto.StockShortage;
import com.skuad.inventory.global.error.BusinessException;
import com.skuad.inventory.global.error.CommonErrorCode;
import com.skuad.inventory.global.util.CodeNormalizer;
import com.skuad.inventory.repository.ItemSnapshotRepository;
import com.skuad.inventory.repository.StockChangeKeyLock;
import com.skuad.inventory.repository.StockChangeRepository;
import com.skuad.inventory.repository.StockChangeVoidRepository;
import com.skuad.inventory.repository.StockMovementRepository;
import com.skuad.inventory.repository.StockRepository;
import com.skuad.inventory.repository.WarehouseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 재고 변경 (IV-API-01 v0, FR-IF-01·02). PO 입고·SO 출고·SO 도착을 주문 단위 한 트랜잭션으로 처리한다.
 * 같은 (주문번호, 처리 종류)는 한 번만 반영하고, 재요청에는 처음 결과를(내용이 다르면 422) 돌려준다(FR-IF-03).
 */
@Service
@RequiredArgsConstructor
public class StockChangeService {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String DUPLICATE_KEY_CONSTRAINT = "uk_stock_change_order";

    /** 주문번호 형식(PO-2026-0001 등). Procurement·Sales 채번 형식("PO-%04d-%04d")을 모두 받는다 */
    private static final Pattern ORDER_NO = Pattern.compile("^[A-Z0-9-]{1,40}$");

    private final TransactionTemplate transactionTemplate;
    private final StockChangeKeyLock keyLock;
    private final StockChangeRepository stockChangeRepository;
    private final StockChangeVoidRepository stockChangeVoidRepository;
    private final WarehouseRepository warehouseRepository;
    private final ItemSnapshotRepository itemSnapshotRepository;
    private final ItemSnapshotService itemSnapshotService;
    private final StockRepository stockRepository;
    private final StockMovementRepository stockMovementRepository;

    public StockChangeResponse change(StockChangeRequest request) {
        Command command = Command.from(request);   // DB를 보기 전에 요청만으로 할 수 있는 검사
        try {
            return transactionTemplate.execute(status -> applyOrReplay(command));
        } catch (DataIntegrityViolationException e) {
            if (!isDuplicateKey(e)) {
                throw e;
            }
            // 같은 키가 동시에 들어와 먼저 들어온 요청이 커밋했다: 그 결과로 응답한다(재고는 한 번만 바뀜)
            return transactionTemplate.execute(status -> replay(command,
                    stockChangeRepository.findByOrderNoAndChangeType(command.orderNo(), command.changeType())
                            .orElseThrow(() -> e)));
        }
    }
    private StockChangeResponse applyOrReplay(Command command) {
        // 같은 키 단독 잠금: 같은 키의 변경은 한 줄로 서고, 결과 조회(IV-API-02)는 이 처리가 끝날 때까지 기다린다
        keyLock.lock(command.orderNo(), command.changeType());
        Optional<StockChange> existing = stockChangeRepository.findByOrderNoAndChangeType(command.orderNo(), command.changeType());
        if (existing.isPresent()) {
            return replay(command, existing.get());
        }
        // 반영 막기(IV-API-08)를 거친 키: 늦게 도착한 요청도 반영하지 않는다(409, 미반영 확정)
        stockChangeVoidRepository.findVoidedAt(command.orderNo(), command.changeType()).ifPresent(voidedAt -> {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("orderNo", command.orderNo());
            details.put("changeType", command.changeType());
            details.put("voidedAt", voidedAt.atZoneSameInstant(SEOUL).toOffsetDateTime());
            throw new BusinessException(StockErrorCode.STOCK_CHANGE_VOIDED, details);
        });
        return apply(command);
    }

    private StockChangeResponse apply(Command command) {
        StockChangeType type = command.changeType();
        Warehouse target = activeWarehouse(command.warehouseCode(), type.targetWarehouseType());
        if (type == StockChangeType.SO_SHIP) {
            activeWarehouse(command.destinationCode(), WarehouseType.BRANCH);
        }
        requireSnapshots(command.skus());

        // 키를 먼저 저장한다: 같은 키의 동시 요청은 여기서 먼저 온 요청이 끝날 때까지 기다렸다가 중복 키 오류가 난다
        StockChange change = stockChangeRepository.save(StockChange.create(type, command.orderNo(),
                command.warehouseCode(), command.destinationCode(), command.businessDate(),
                command.actorEmployeeNo(), command.actorName()));

        List<Command.Line> moving = command.lines().stream().filter(line -> line.quantity() > 0).toList();
        // 삽입도 SKU 오름차순으로: 동시 요청이 같은 순서로 키를 잡아야 교착이 생기지 않는다(findForUpdate와 같은 순서)
        Set<String> movingSkus = moving.stream().map(Command.Line::sku).collect(Collectors.toCollection(TreeSet::new));
        if (!type.isDeduction()) {
            movingSkus.forEach(sku -> stockRepository.insertIfAbsent(target.getId(), sku));
        }
        Map<String, Stock> stocks = movingSkus.isEmpty() ? Map.of()
                : stockRepository.findForUpdate(target.getId(), movingSkus).stream()
                        .collect(Collectors.toMap(Stock::getSku, Function.identity()));

        if (type.isDeduction()) {
            requireEnoughStock(moving, stocks);   // 한 라인이라도 부족하면 아무것도 바꾸지 않고 전체 거부
        }

        List<StockMovement> movements = new ArrayList<>();
        for (Command.Line line : command.lines()) {
            if (line.quantity() == 0) {   // SO 도착 수량 0: 재고·원장 그대로(D-04)
                change.addLine(line.lineNo(), line.sku(), 0, null);
                continue;
            }
            Stock stock = stocks.get(line.sku());
            int after = type.isDeduction() ? stock.decrease(line.quantity()) : increaseWithinLimit(stock, line);
            int delta = type.isDeduction() ? -line.quantity() : line.quantity();
            change.addLine(line.lineNo(), line.sku(), line.quantity(), after);
            movements.add(StockMovement.ofStockChange(change, target.getId(), line.sku(), delta, after));
        }
        stockMovementRepository.saveAll(movements);
        return StockChangeResponse.of(change, false);
    }

    /** 더한 결과가 현재고 최대치(int)를 넘으면 400. 예외가 트랜잭션 밖으로 나가므로 앞 라인 변경도 함께 롤백된다 */
    private static int increaseWithinLimit(Stock stock, Command.Line line) {
        try {
            return stock.increase(line.quantity());
        } catch (ArithmeticException e) {
            throw new BusinessException(CommonErrorCode.VALIDATION_ERROR,
                    Map.of("lines", "lineNo " + line.lineNo() + ": 처리 후 현재고가 최대치(" + Integer.MAX_VALUE + ")를 넘습니다."));
        }
    }

    /** 같은 키의 재요청: 내용이 같으면 처음 결과 그대로, 다르면 422(처음 요청은 이미 반영된 상태) */
    private StockChangeResponse replay(Command command, StockChange original) {
        if (!command.sameContentAs(original)) {
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("businessDate", original.getBusinessDate());
            summary.put("warehouseCode", original.getWarehouseCode());
            summary.put("destinationWarehouseCode", original.getDestinationCode());
            summary.put("lineCount", original.getLines().size());
            summary.put("processedAt", original.getProcessedAt().atZone(SEOUL).toOffsetDateTime());
            throw new BusinessException(StockErrorCode.STOCK_CHANGE_KEY_MISMATCH, Map.of("original", summary));
        }
        return StockChangeResponse.of(original, true);
    }

    /**
     * 창고 검사(D-24): 없으면 404, 유형이 다르면 400 WAREHOUSE_TYPE_MISMATCH, 비활성이면 400 WAREHOUSE_INACTIVE.
     * 대상 창고(SO 출고는 수령 지점도)를 공유 잠금으로 읽는다(ERD 5.1): 재고 변경끼리는 동시에 진행되고,
     * 그 창고의 비활성화(행 쓰기 잠금, WH-API-05)와는 순서가 정해진다 — 변경이 먼저면 비활성화가 재고를 보고 거절,
     * 비활성화가 먼저면 이 검사에서 WAREHOUSE_INACTIVE.
     */
    private Warehouse activeWarehouse(String code, WarehouseType expectedType) {
        Warehouse warehouse = warehouseRepository.findByCodeForShare(code).orElseThrow(() ->
                new BusinessException(WarehouseErrorCode.WAREHOUSE_NOT_FOUND, Map.of("warehouseCode", code)));
        if (warehouse.getType() != expectedType) {
            throw new BusinessException(WarehouseErrorCode.WAREHOUSE_TYPE_MISMATCH,
                    Map.of("warehouseCode", code, "expectedType", expectedType));
        }
        if (!warehouse.isActive()) {
            throw new BusinessException(WarehouseErrorCode.WAREHOUSE_INACTIVE, Map.of("warehouseCode", code));
        }
        return warehouse;
    }

    /**
     * 부품 사본에 없는 SKU는 Item 원본(IT-API-08)에서 채운다(FR-IF-07, DEC-113).
     * Item에도 없으면 404 ITEM_NOT_FOUND, Item을 부를 수 없으면 503 ITEM_SERVICE_UNAVAILABLE(둘 다 재고 안 바뀜)
     */
    private void requireSnapshots(Set<String> skus) {
        Set<String> found = itemSnapshotRepository.findAllById(skus).stream()
                .map(ItemSnapshot::getSku)
                .collect(Collectors.toSet());
        List<String> missing = skus.stream().filter(sku -> !found.contains(sku)).sorted().toList();
        if (!missing.isEmpty()) {
            itemSnapshotService.fillMissing(missing);
        }
    }

    /** 재고 행이 없으면 현재고 0으로 본다(FR-IF-02) */
    private static void requireEnoughStock(List<Command.Line> lines, Map<String, Stock> stocks) {
        List<StockShortage> shortages = new ArrayList<>();
        for (Command.Line line : lines) {
            Stock stock = stocks.get(line.sku());
            int current = (stock == null) ? 0 : stock.getCurrentQuantity();
            if (current < line.quantity()) {
                shortages.add(new StockShortage(line.lineNo(), line.sku(), line.quantity(), current));
            }
        }
        if (!shortages.isEmpty()) {
            throw new BusinessException(StockErrorCode.STOCK_INSUFFICIENT, Map.of("lines", shortages));
        }
    }

    private static boolean isDuplicateKey(DataIntegrityViolationException e) {
        String message = e.getMostSpecificCause().getMessage();
        return message != null && message.contains(DUPLICATE_KEY_CONSTRAINT);
    }

    /** 정규화·검증을 마친 요청. 라인은 lineNo 오름차순 */
    private record Command(StockChangeType changeType, String orderNo, String warehouseCode, String destinationCode,
                           LocalDate businessDate, String actorEmployeeNo, String actorName, List<Line> lines) {

        record Line(int lineNo, String sku, int quantity) {
        }

        static Command from(StockChangeRequest request) {
            StockChangeType type = StockChangeType.valueOf(request.changeType());
            String orderNo = CodeNormalizer.normalize(request.orderNo());
            String destination = (request.destinationWarehouseCode() == null || request.destinationWarehouseCode().isBlank())
                    ? null : CodeNormalizer.normalize(request.destinationWarehouseCode());
            Map<String, String> errors = new LinkedHashMap<>();

            // 영문 대문자·숫자·하이픈만: 결과 조회(IV-API-02)는 주문번호를 경로 한 칸으로 받아서 '/' 같은 글자가 있으면 조회할 수 없다
            if (!ORDER_NO.matcher(orderNo).matches()) {
                errors.put("orderNo", "영문 대문자·숫자·하이픈 1~40자여야 합니다.");
            } else if (!orderNo.startsWith(type.orderNoPrefix())) {
                errors.put("orderNo", type + "의 주문번호는 " + type.orderNoPrefix() + "로 시작해야 합니다.");
            }
            if (type == StockChangeType.SO_SHIP && destination == null) {
                errors.put("destinationWarehouseCode", "SO_SHIP에는 수령 지점이 필요합니다.");
            }
            if (type != StockChangeType.SO_SHIP && destination != null) {
                errors.put("destinationWarehouseCode", "SO_SHIP에서만 보낼 수 있습니다.");
            }

            List<Line> lines = new ArrayList<>();
            Set<Integer> lineNos = new HashSet<>();
            Set<String> skus = new HashSet<>();
            for (StockChangeRequest.Line raw : request.lines()) {
                String sku = CodeNormalizer.normalize(raw.sku());
                if (!CodeNormalizer.isValidSku(sku)) {
                    errors.putIfAbsent("lines", "형식이 올바르지 않은 SKU: " + raw.sku());
                } else if (!skus.add(sku)) {
                    errors.putIfAbsent("lines", "SKU가 중복됩니다: " + sku);
                }
                if (!lineNos.add(raw.lineNo())) {
                    errors.putIfAbsent("lines", "lineNo가 중복됩니다: " + raw.lineNo());
                }
                if (type != StockChangeType.SO_ARRIVE && raw.quantity() < 1) {
                    errors.putIfAbsent("lines", type + "의 수량은 1 이상이어야 합니다.");
                }
                lines.add(new Line(raw.lineNo(), sku, raw.quantity()));
            }
            if (!errors.isEmpty()) {
                throw new BusinessException(CommonErrorCode.VALIDATION_ERROR, errors);
            }
            lines.sort(Comparator.comparingInt(Line::lineNo));
            return new Command(type, orderNo, CodeNormalizer.normalize(request.warehouseCode()), destination,
                    request.businessDate(), request.actor().employeeNumber().strip(), request.actor().name().strip(), lines);
        }

        Set<String> skus() {
            return lines.stream().map(Line::sku).collect(Collectors.toCollection(TreeSet::new));
        }

        /** 멱등 비교 대상: 업무일·창고·수령 지점·실행자 사번·라인(lineNo·sku·quantity) (07 게시본 처리 규칙 1) */
        boolean sameContentAs(StockChange original) {
            List<Line> originalLines = original.getLines().stream()
                    .map((StockChangeLine line) -> new Line(line.getLineNo(), line.getSku(), line.getQuantity()))
                    .toList();
            return businessDate.equals(original.getBusinessDate())
                    && warehouseCode.equals(original.getWarehouseCode())
                    && Objects.equals(destinationCode, original.getDestinationCode())
                    && actorEmployeeNo.equals(original.getActorEmployeeNo())
                    && lines.equals(originalLines);
        }
    }
}
