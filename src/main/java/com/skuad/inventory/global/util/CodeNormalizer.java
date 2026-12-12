package com.skuad.inventory.global.util;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 업무 코드(SKU·창고 코드·소속 코드) 정규화 (06 계약 공통 규칙).
 * 받는 쪽이 앞뒤 공백을 지우고 대문자로 바꾼 뒤 비교·형식 검사한다. 저장·응답은 항상 대문자.
 */
public final class CodeNormalizer {

    /** SKU 형식: 영문 대문자·숫자·하이픈 1~50자 (FR-IT-01) */
    private static final Pattern SKU_PATTERN = Pattern.compile("^[A-Z0-9-]{1,50}$");

    // final class + private 생성자: 객체를 만들 필요가 없는 도구 모음 클래스라는 표시.(상속 막음)
    // 생성자를 하나도 안 쓰면 자바가 public 기본 생성자를 자동으로 만든다. private으로 직접 만들어서 자바가 자동으로 만드는 걸 막음.
    private CodeNormalizer() {
    }

    /** null은 빈 문자열로 바꾼다(형식 검사에서 걸리게) */
    // skus: [null]이 들어와도 NPE(500)가 아니라 형식 오류(400)로 처리하기 위함
    public static String normalize(String code) {
        return (code == null) ? "" : code.strip().toUpperCase(Locale.ROOT);
    }

    /** 정규화한 SKU가 형식에 맞는지 */
    public static boolean isValidSku(String normalizedSku) {
        return SKU_PATTERN.matcher(normalizedSku).matches();
    }
}
