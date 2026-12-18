package com.skuad.inventory.service;

import java.util.Map;
import java.util.regex.Pattern;

import com.skuad.inventory.domain.StockChangeType;
import com.skuad.inventory.dto.StockChangeResultResponse;
import com.skuad.inventory.global.error.BusinessException;
import com.skuad.inventory.global.error.CommonErrorCode;
import com.skuad.inventory.global.util.CodeNormalizer;
import com.skuad.inventory.repository.StockChangeKeyLock;
import com.skuad.inventory.repository.StockChangeRepository;
import com.skuad.inventory.repository.StockChangeVoidRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 재고 변경 반영 막기 (IV-API-08, DEC-111·DEC-116). 재시도까지 결과를 확정하지 못한 주문을 호출자가 취소하기 전에,
 * "이 키는 반영되지 않았고 앞으로도 반영되지 않는다"를 확정한다. 같은 키 단독 잠금 안에서:
 * - 이미 반영됐으면 200 APPLIED + 처음 결과(막지 않음) → 호출자는 그 결과로 주문 완료
 * - 아니면 막기 기록을 남기고 200 VOIDED → 이후 같은 키의 IV-API-01은 409 STOCK_CHANGE_VOIDED, IV-API-02는 VOIDED
 * 막기는 되돌리지 않는다. 같은 막기를 다시 보내면 다시 VOIDED
 */
@Service
@RequiredArgsConstructor
public class StockChangeVoidService {

    /** IV-API-01과 같은 주문번호 형식 */
    private static final Pattern ORDER_NO = Pattern.compile("^[A-Z0-9-]{1,40}$");

    private final StockChangeKeyLock keyLock;
    private final StockChangeRepository stockChangeRepository;
    private final StockChangeVoidRepository stockChangeVoidRepository;

    /** callerService = 검증된 호출자(client_id). dev(토큰 없음)면 그 처리 종류의 호출자로 기록 */
    @Transactional
    public StockChangeResultResponse voidChange(String rawOrderNo, StockChangeType changeType, String callerService) {
        String orderNo = CodeNormalizer.normalize(rawOrderNo);
        if (!ORDER_NO.matcher(orderNo).matches()) {
            throw new BusinessException(CommonErrorCode.VALIDATION_ERROR, Map.of("orderNo", "영문 대문자·숫자·하이픈 1~40자여야 합니다."));
        }
        if (!orderNo.startsWith(changeType.orderNoPrefix())) {
            throw new BusinessException(CommonErrorCode.VALIDATION_ERROR,
                    Map.of("orderNo", changeType + "의 주문번호는 " + changeType.orderNoPrefix() + "로 시작해야 합니다."));
        }
        keyLock.lock(orderNo, changeType);   // 처리 중인 같은 키의 변경이 있으면 끝날 때까지 기다린다
        return stockChangeRepository.findByOrderNoAndChangeType(orderNo, changeType)
                .map(StockChangeResultResponse::applied)
                .orElseGet(() -> {
                    stockChangeVoidRepository.insertIfAbsent(orderNo, changeType,
                            (callerService == null) ? changeType.callerService() : callerService);
                    return StockChangeResultResponse.voided();
                });
    }
}
