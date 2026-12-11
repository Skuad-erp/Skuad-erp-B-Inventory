package com.skuad.inventory.service;

import java.util.Map;

import com.skuad.inventory.domain.StockChangeType;
import com.skuad.inventory.dto.StockChangeResultResponse;
import com.skuad.inventory.global.error.BusinessException;
import com.skuad.inventory.global.error.CommonErrorCode;
import com.skuad.inventory.global.util.CodeNormalizer;
import com.skuad.inventory.repository.StockChangeKeyLock;
import com.skuad.inventory.repository.StockChangeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 재고 변경 결과 조회 (IV-API-02, FR-IF-03). 재고·원장은 바꾸지 않는다.
 * IV-API-01 응답을 못 받았거나(타임아웃·5xx) 422를 받은 호출자가, 다시 반영하지 않고 반영 여부와 처음 결과를 확인한다.
 */
@Service
@RequiredArgsConstructor
public class StockChangeResultService {

    private final StockChangeKeyLock keyLock;
    private final StockChangeRepository stockChangeRepository;

    /**
     * 같은 키를 처리 중이면 끝날 때까지 기다린 뒤 조회한다 → NOT_APPLIED는 "아직"이 아니라 "반영 안 됨" 확정.
     * 주문번호는 IV-API-01과 같게 앞뒤 공백 제거 + 대문자로 맞춘다. 없는 키도 404가 아니라 NOT_APPLIED(경로 오류와 구분)
     */
    @Transactional(readOnly = true)
    public StockChangeResultResponse getResult(String rawOrderNo, StockChangeType changeType) {
        String orderNo = CodeNormalizer.normalize(rawOrderNo);
        keyLock.lockShared(orderNo, changeType);
        return stockChangeRepository.findByOrderNoAndChangeType(orderNo, changeType)
                .map(StockChangeResultResponse::applied)
                .orElseGet(StockChangeResultResponse::notApplied);
    }

    /** 경로의 처리 종류 문자열 → enum. 세 값이 아니면 400 VALIDATION_ERROR (대소문자도 정확히) */
    public static StockChangeType parseChangeType(String changeType) {
        for (StockChangeType type : StockChangeType.values()) {
            if (type.name().equals(changeType)) {
                return type;
            }
        }
        throw new BusinessException(CommonErrorCode.VALIDATION_ERROR,
                Map.of("changeType", "PO_RECEIVE, SO_SHIP, SO_ARRIVE 중 하나여야 합니다."));
    }
}
