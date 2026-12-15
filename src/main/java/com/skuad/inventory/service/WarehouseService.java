package com.skuad.inventory.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.skuad.inventory.client.SalesClient;
import com.skuad.inventory.client.SalesClient.OutboundStatus;
import com.skuad.inventory.client.SalesClient.SalesUnavailableException;
import com.skuad.inventory.domain.Warehouse;
import com.skuad.inventory.domain.WarehouseErrorCode;
import com.skuad.inventory.domain.WarehouseType;
import com.skuad.inventory.dto.WarehouseCreateRequest;
import com.skuad.inventory.dto.WarehouseDetailResponse;
import com.skuad.inventory.dto.WarehouseListItemResponse;
import com.skuad.inventory.dto.WarehouseOptionResponse;
import com.skuad.inventory.dto.WarehouseSearchRequest;
import com.skuad.inventory.dto.WarehouseUpdateRequest;
import com.skuad.inventory.global.error.BusinessException;
import com.skuad.inventory.global.error.CommonErrorCode;
import com.skuad.inventory.global.response.ListResponse;
import com.skuad.inventory.global.response.PageResponse;
import com.skuad.inventory.global.security.LoginUser;
import com.skuad.inventory.global.util.CodeNormalizer;
import com.skuad.inventory.repository.StockRepository;
import com.skuad.inventory.repository.WarehouseActivationLock;
import com.skuad.inventory.repository.WarehouseRepository;
import com.skuad.inventory.repository.WarehouseSpecifications;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 창고 관리 외부 API (WH-API-01~06, FR-WH-01~04). 내부 API 조회는 WarehouseQueryService */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WarehouseService {

    /** V1__init.sql의 창고 코드 유일 제약 이름 */
    private static final String CODE_UNIQUE_CONSTRAINT = "uk_warehouse_code";

    private final WarehouseRepository warehouseRepository;
    private final StockRepository stockRepository;
    private final WarehouseActivationLock activationLock;
    private final SalesClient salesClient;

    /** WH-API-02 창고 목록: 조건 검색 + 정렬 + 페이지. 담당 창고 이름은 한 번에 모아서 가져온다 */
    public PageResponse<WarehouseListItemResponse> search(WarehouseSearchRequest request) {
        Specification<Warehouse> spec = Specification.allOf(
                WarehouseSpecifications.keywordContains(request.keyword()),
                WarehouseSpecifications.typeIs(request.type()),
                WarehouseSpecifications.statusIs(request.status()));
        Page<Warehouse> page = warehouseRepository.findAll(spec, request.toPageable());
        Map<String, Warehouse> supplies = suppliesOf(page.getContent());
        return PageResponse.from(page.map(warehouse -> WarehouseListItemResponse.of(warehouse,
                warehouse.getSupplyWarehouseCode() == null ? null : supplies.get(warehouse.getSupplyWarehouseCode()))));
    }

    /** WH-API-03 창고 상세. 없으면 404 WAREHOUSE_NOT_FOUND (비활성 창고도 조회됨) */
    public WarehouseDetailResponse getDetail(String rawCode) {
        return toDetail(find(rawCode));
    }

    /**
     * WH-API-06 재고 조회용 창고 선택 목록: 활성 창고만, 본사 창고 먼저·코드 오름차순.
     * 지점 사용자는 자기 지점 창고만(NFR-05). user가 null이면(dev 프로필, 인증 없음) 전체
     */
    public ListResponse<WarehouseOptionResponse> getOptions(LoginUser user) {
        List<WarehouseOptionResponse> options = warehouseRepository.findByActiveTrueOrderByTypeAscCodeAsc().stream()
                .filter(warehouse -> user == null || user.canAccessWarehouse(warehouse.getCode()))
                .map(WarehouseOptionResponse::from)
                .toList();
        return ListResponse.of(options);
    }

    /**
     * WH-API-01 창고 등록. 코드 중복은 Item 부품 등록과 같이 두 겹으로 막는다
     * (먼저 조회 → 그 사이 다른 요청이 먼저 저장했으면 DB 유일 제약 위반을 같은 오류로 바꿈)
     */
    @Transactional
    public WarehouseDetailResponse create(WarehouseCreateRequest request) {
        WarehouseType type = WarehouseType.valueOf(request.type());
        Map<String, String> errors = new LinkedHashMap<>();
        String expectedPrefix = (type == WarehouseType.HQ) ? "WH-HQ-" : "WH-BR-";
        if (!request.code().startsWith(expectedPrefix)) {
            errors.put("code", type + " 창고 코드는 " + expectedPrefix + "로 시작해야 합니다.");
        }
        checkSupplyWarehouse(type, request.supplyWarehouseCode(), true, errors);
        if (!errors.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION_ERROR, errors);
        }
        if (warehouseRepository.existsByCode(request.code())) {
            throw new BusinessException(WarehouseErrorCode.WAREHOUSE_CODE_DUPLICATED, Map.of("code", request.code()));
        }
        try {
            Warehouse saved = warehouseRepository.saveAndFlush(Warehouse.create(request.code(), request.name(), type,
                    request.supplyWarehouseCode(), request.address()));
            return toDetail(saved);
        } catch (DataIntegrityViolationException e) {
            if (e.getCause() instanceof ConstraintViolationException violation
                    && CODE_UNIQUE_CONSTRAINT.equals(violation.getConstraintName())) {
                throw new BusinessException(WarehouseErrorCode.WAREHOUSE_CODE_DUPLICATED, Map.of("code", request.code()));
            }
            throw e;
        }
    }

    /**
     * WH-API-04 창고 수정. 보낸 칸만 바꾼다. 코드·유형은 지금 값과 다르면 400 IMMUTABLE_FIELD(D-09),
     * version이 다르면 409 + details.currentVersion(화면에서 본 뒤 다른 사람이 수정함).
     * 확인과 저장 사이에 다른 수정이 끼어들면 @Version이 막고, 이때는 최신 값을 모르므로 currentVersion 없이 409
     */
    @Transactional
    public WarehouseDetailResponse update(String rawCode, WarehouseUpdateRequest request) {
        Warehouse warehouse = find(rawCode);

        Map<String, String> immutable = new LinkedHashMap<>();
        if (request.code() != null && !request.code().equals(warehouse.getCode())) {
            immutable.put("code", "창고 코드는 수정할 수 없습니다.");
        }
        if (request.type() != null && !request.type().equals(warehouse.getType().name())) {
            immutable.put("type", "창고 유형은 수정할 수 없습니다.");
        }
        if (!immutable.isEmpty()) {
            throw new BusinessException(CommonErrorCode.IMMUTABLE_FIELD, immutable);
        }
        if (request.version() != warehouse.getVersion()) {
            throw versionConflict(warehouse);
        }

        Map<String, String> errors = new LinkedHashMap<>();
        if (request.supplyWarehouseCode() != null) {
            checkSupplyWarehouse(warehouse.getType(), request.supplyWarehouseCode(), false, errors);
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(CommonErrorCode.VALIDATION_ERROR, errors);
        }

        if (request.name() != null) {
            warehouse.rename(request.name());
        }
        if (request.address() != null) {
            warehouse.changeAddress(request.address().isBlank() ? null : request.address().strip());
        }
        if (request.supplyWarehouseCode() != null) {
            warehouse.changeSupplyWarehouse(request.supplyWarehouseCode());
        }
        try {
            return toDetail(warehouseRepository.saveAndFlush(warehouse));
        } catch (ObjectOptimisticLockingFailureException e) {
            // 확인 뒤 저장 사이에 다른 수정이 먼저 커밋됨. 이 트랜잭션에선 최신 version을 알 수 없어 currentVersion 없이 409
            throw new BusinessException(WarehouseErrorCode.WAREHOUSE_VERSION_CONFLICT);
        }
    }

    /**
     * WH-API-05 창고 활성·비활성 전환(FR-WH-04). 이미 그 상태면 아무것도 바꾸지 않고 200.
     * 1) 전환끼리는 advisory lock으로 한 번에 하나씩(WarehouseActivationLock)
     * 2) 대상 창고 행은 FOR UPDATE: 같은 지점으로 가는 SO 출고(FOR SHARE)는 이 전환이 끝날 때까지 기다리고,
     *    비활성화가 커밋되면 비활성 지점을 보고 거절된다(ERD 5.2)
     */
    @Transactional
    public WarehouseDetailResponse changeActivation(String rawCode, boolean active) {
        activationLock.lock();
        Warehouse warehouse = warehouseRepository.findByCodeForUpdate(CodeNormalizer.normalize(rawCode))
                .orElseThrow(() -> new BusinessException(WarehouseErrorCode.WAREHOUSE_NOT_FOUND));
        if (warehouse.isActive() == active) {
            return toDetail(warehouse);
        }
        if (active) {
            checkReactivation(warehouse);
        } else {
            checkDeactivation(warehouse);
        }
        warehouse.changeActive(active);
        return toDetail(warehouseRepository.saveAndFlush(warehouse));
    }

    /** 재활성화는 언제든 가능(FR-WH-04). 단 지점은 담당 본사 창고가 활성이어야 한다(ERD 5.3). 아니면 담당 창고를 먼저 바꾼다(WH-API-04) */
    private void checkReactivation(Warehouse warehouse) {
        if (warehouse.getType() != WarehouseType.BRANCH) {
            return;
        }
        boolean activeHeadquarters = warehouseRepository.findByCode(warehouse.getSupplyWarehouseCode())
                .filter(supply -> supply.getType() == WarehouseType.HQ && supply.isActive())
                .isPresent();
        if (!activeHeadquarters) {
            throw new BusinessException(CommonErrorCode.VALIDATION_ERROR,
                    Map.of("supplyWarehouseCode", "담당 본사 창고가 비활성입니다. 담당 창고를 먼저 바꿔 주세요."));
        }
    }

    /**
     * 비활성화 조건(FR-WH-04, D-10·D-23, DEC-106). 순서: 재고(Inventory 안) → 본사 창고 규칙 또는 Sales 출고 상태
     * - 재고가 1개라도 남음 → 400 WAREHOUSE_HAS_STOCK
     * - 본사 창고: 마지막 활성 본사 창고, 활성 지점의 담당 창고 → 400 WAREHOUSE_IN_USE_AS_SUPPLY (details.reason)
     * - 지점: SO-API-11 도착 대기 주문 → 400 WAREHOUSE_HAS_SHIPPED_ORDERS,
     *   출고 처리 중·결과 미확정 또는 Sales 확인 실패 → 409 WAREHOUSE_DEACTIVATION_PENDING (비활성화하지 않음, 공통 결정 8)
     */
    private void checkDeactivation(Warehouse warehouse) {
        String code = warehouse.getCode();
        if (stockRepository.existsByWarehouseIdAndCurrentQuantityGreaterThan(warehouse.getId(), 0)) {
            throw new BusinessException(WarehouseErrorCode.WAREHOUSE_HAS_STOCK, Map.of("warehouseCode", code));
        }
        if (warehouse.getType() == WarehouseType.HQ) {
            if (warehouseRepository.countByTypeAndActiveTrue(WarehouseType.HQ) <= 1) {
                throw new BusinessException(WarehouseErrorCode.WAREHOUSE_IN_USE_AS_SUPPLY,
                        Map.of("warehouseCode", code, "reason", "LAST_ACTIVE_HQ"));
            }
            if (warehouseRepository.existsBySupplyWarehouseCodeAndActiveTrue(code)) {
                throw new BusinessException(WarehouseErrorCode.WAREHOUSE_IN_USE_AS_SUPPLY,
                        Map.of("warehouseCode", code, "reason", "SUPPLYING_ACTIVE_BRANCH"));
            }
            return;
        }
        OutboundStatus status;
        try {
            status = salesClient.getOutboundStatus(code);
        } catch (SalesUnavailableException e) {
            log.warn("지점 비활성화 보류: Sales 출고 상태 확인 실패 warehouseCode={}", code, e);
            throw new BusinessException(WarehouseErrorCode.WAREHOUSE_DEACTIVATION_PENDING,
                    Map.of("warehouseCode", code, "reason", "SALES_UNAVAILABLE"));
        }
        if (status.hasShippedOrders()) {
            throw new BusinessException(WarehouseErrorCode.WAREHOUSE_HAS_SHIPPED_ORDERS, Map.of("warehouseCode", code));
        }
        if (status.hasUnresolvedShipment()) {
            throw new BusinessException(WarehouseErrorCode.WAREHOUSE_DEACTIVATION_PENDING,
                    Map.of("warehouseCode", code, "reason", "UNRESOLVED_SHIPMENT"));
        }
    }

    /**
     * 담당 창고 규칙(FR-WH-01·03): 지점은 활성 본사 창고가 있어야 하고, 본사 창고에는 넣을 수 없다.
     * 담당 본사 창고는 공유 잠금으로 읽어 그 창고의 비활성화(FOR UPDATE)와 순서를 정한다(ERD 5.3):
     * 비활성화가 먼저면 끝날 때까지 기다렸다가 비활성을 보고 거절, 등록·수정이 먼저면 비활성화가 이 지점을 보고 거절
     * @param required 등록이면 지점에 필수, 수정이면 보낸 경우만 검사
     */
    private void checkSupplyWarehouse(WarehouseType type, String supplyCode, boolean required, Map<String, String> errors) {
        if (type == WarehouseType.HQ) {
            if (supplyCode != null) {
                errors.put("supplyWarehouseCode", "본사 창고에는 담당 창고를 넣을 수 없습니다.");
            }
            return;
        }
        if (supplyCode == null) {
            if (required) {
                errors.put("supplyWarehouseCode", "지점 창고는 담당 본사 창고가 필요합니다.");
            }
            return;
        }
        boolean activeHeadquarters = warehouseRepository.findByCodeForShare(supplyCode)
                .filter(supply -> supply.getType() == WarehouseType.HQ && supply.isActive())
                .isPresent();
        if (!activeHeadquarters) {
            errors.put("supplyWarehouseCode", "활성 본사 창고 코드여야 합니다.");
        }
    }

    private Warehouse find(String rawCode) {
        return warehouseRepository.findByCode(CodeNormalizer.normalize(rawCode))
                .orElseThrow(() -> new BusinessException(WarehouseErrorCode.WAREHOUSE_NOT_FOUND));
    }

    private WarehouseDetailResponse toDetail(Warehouse warehouse) {
        Warehouse supply = (warehouse.getSupplyWarehouseCode() == null) ? null
                : warehouseRepository.findByCode(warehouse.getSupplyWarehouseCode()).orElse(null);
        return WarehouseDetailResponse.of(warehouse, supply);
    }

    /** 담당 창고 코드 → 창고. 본사 창고만 있는 페이지면 빈 Map(Map.of()는 get(null)에서 예외가 나므로 위에서 null을 먼저 거른다) */
    private Map<String, Warehouse> suppliesOf(List<Warehouse> warehouses) {
        List<String> codes = warehouses.stream().map(Warehouse::getSupplyWarehouseCode)
                .filter(Objects::nonNull).distinct().toList();
        if (codes.isEmpty()) {
            return Map.of();
        }
        return warehouseRepository.findByCodeIn(codes).stream()
                .collect(Collectors.toMap(Warehouse::getCode, Function.identity()));
    }

    private static BusinessException versionConflict(Warehouse warehouse) {
        return new BusinessException(WarehouseErrorCode.WAREHOUSE_VERSION_CONFLICT,
                Map.of("currentVersion", warehouse.getVersion()));
    }
}
