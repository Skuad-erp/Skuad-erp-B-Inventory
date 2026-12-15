package com.skuad.inventory.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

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
import com.skuad.inventory.repository.WarehouseRepository;
import com.skuad.inventory.repository.WarehouseSpecifications;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 창고 관리 외부 API (WH-API-01·02·03·04·06, FR-WH-01~03). 내부 API 조회는 WarehouseQueryService */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WarehouseService {

    /** V1__init.sql의 창고 코드 유일 제약 이름 */
    private static final String CODE_UNIQUE_CONSTRAINT = "uk_warehouse_code";

    private final WarehouseRepository warehouseRepository;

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
     * 담당 창고 규칙(FR-WH-01·03): 지점은 활성 본사 창고가 있어야 하고, 본사 창고에는 넣을 수 없다.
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
        boolean activeHeadquarters = warehouseRepository.findByCode(supplyCode)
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
