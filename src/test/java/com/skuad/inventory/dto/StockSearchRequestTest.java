package com.skuad.inventory.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

/**
 * 재고 목록 상태 필터 검사(PR #25 리뷰). 요청 스레드 스택(Tomcat 작업 스레드 기본 1MB)에서도 아주 긴 값이 스택을 넘치게 하지 않는지,
 * 스택을 512KB로 줄인 스레드에서 검사를 돌려 확인한다(테스트 메인 스레드는 스택이 커서 재현되지 않음)
 */
class StockSearchRequestTest {

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void 아주_긴_상태_필터도_작은_스택에서_검사가_끝난다() throws Exception {
        String manyOuts = String.join(",", Collections.nCopies(1536, "OUT"));
        assertThat(validateOnSmallStack(manyOuts)).isEmpty();
        assertThat(validateOnSmallStack(manyOuts + ",LOW")).extracting(v -> v.getPropertyPath().toString())
                .containsExactly("status");
    }

    private static Set<ConstraintViolation<StockSearchRequest>> validateOnSmallStack(String status) throws Exception {
        AtomicReference<Set<ConstraintViolation<StockSearchRequest>>> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread thread = new Thread(null, () -> {
            try {
                result.set(VALIDATOR.validate(new StockSearchRequest(null, null, status, null, null, null, null)));
            } catch (Throwable e) {
                failure.set(e);
            }
        }, "small-stack", 512 * 1024);
        thread.start();
        thread.join();
        assertThat(failure.get()).as("검사 중 예외(StackOverflowError 등)").isNull();
        return result.get();
    }
}
