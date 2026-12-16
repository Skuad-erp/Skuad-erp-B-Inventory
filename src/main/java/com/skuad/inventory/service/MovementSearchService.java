package com.skuad.inventory.service;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.skuad.inventory.domain.Warehouse;
import com.skuad.inventory.domain.WarehouseErrorCode;
import com.skuad.inventory.dto.MovementListItemResponse;
import com.skuad.inventory.dto.MovementSearchRequest;
import com.skuad.inventory.global.error.BusinessException;
import com.skuad.inventory.global.error.CommonErrorCode;
import com.skuad.inventory.global.response.PageResponse;
import com.skuad.inventory.global.security.LoginUser;
import com.skuad.inventory.repository.MovementSearchRepository;
import com.skuad.inventory.repository.WarehouseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 재고 이동 이력 목록 (MV-API-01, FR-MV-03) — 웹 IV-03.
 * - 기간: 서울 날짜. 종료일 기본 오늘, 시작일 기본 종료일 포함 30일, 최대 365일(그날 포함), 시작일 ≤ 종료일. 어기면 400
 *   (오류 칸은 종료일을 보냈으면 endDate, 아니면 startDate — 웹 목과 같음, DEC-112)
 * - 창고: 고르지 않으면 범위의 모든 창고(비활성 포함). 없는 창고·지점의 다른 창고는 404 WAREHOUSE_NOT_FOUND(존재를 숨김)
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MovementSearchService {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    static final int DEFAULT_DAYS = 30;
    static final int MAX_DAYS = 365;

    private final MovementSearchRepository movementSearchRepository;
    private final WarehouseRepository warehouseRepository;

    /** @param user null이면 dev 프로필(인증 없음) → 본사처럼 전체 */
    public PageResponse<MovementListItemResponse> search(MovementSearchRequest request, LoginUser user) {
        LocalDate to = (request.endDate() == null) ? LocalDate.now(SEOUL) : parse("endDate", request.endDate());
        LocalDate from = (request.startDate() == null) ? to.minusDays(DEFAULT_DAYS - 1) : parse("startDate", request.startDate());
        String rangeField = (request.endDate() == null) ? "startDate" : "endDate";
        if (from.isAfter(to)) {
            throw new BusinessException(CommonErrorCode.VALIDATION_ERROR, Map.of(rangeField, "시작일은 종료일보다 늦을 수 없습니다."));
        }
        if (to.isAfter(from.plusDays(MAX_DAYS - 1))) {
            throw new BusinessException(CommonErrorCode.VALIDATION_ERROR, Map.of(rangeField, "조회 기간은 최대 365일입니다."));
        }
        MovementSearchRepository.Page page = movementSearchRepository.search(scope(request.warehouseCodes(), user),
                from.atStartOfDay(SEOUL).toOffsetDateTime(), to.plusDays(1).atStartOfDay(SEOUL).toOffsetDateTime(),
                request.keyword(), request.movementTypes(), request.sort(), request.direction(),
                request.pageSize(), request.offset());
        int totalPages = (int) Math.ceil((double) page.totalCount() / request.pageSize());
        return new PageResponse<>(page.rows(), page.totalCount(), totalPages);
    }

    /** 조회할 창고 코드. null = 모든 창고(본사, 비활성 포함), 지점은 자기 지점 하나 */
    private List<String> scope(List<String> requested, LoginUser user) {
        boolean headquarters = (user == null || user.isHeadquarters());
        if (requested == null) {
            return headquarters ? null : List.of(user.tenancyCode());
        }
        Set<String> existing = warehouseRepository.findByCodeIn(requested).stream()
                .map(Warehouse::getCode).collect(Collectors.toSet());
        requested.stream()
                .filter(code -> !existing.contains(code) || (!headquarters && !user.canAccessWarehouse(code)))
                .findFirst()
                .ifPresent(code -> {
                    throw new BusinessException(WarehouseErrorCode.WAREHOUSE_NOT_FOUND, Map.of("warehouseCode", code));
                });
        return requested;
    }

    /** 형식(yyyy-MM-dd)은 요청에서 검사했고, 여기서는 없는 날짜(2026-02-30 등)를 400으로 */
    private static LocalDate parse(String field, String value) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeException e) {
            throw new BusinessException(CommonErrorCode.VALIDATION_ERROR, Map.of(field, "없는 날짜입니다."));
        }
    }
}
