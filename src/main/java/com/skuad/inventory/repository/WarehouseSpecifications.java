package com.skuad.inventory.repository;

import java.util.Locale;

import com.skuad.inventory.domain.Warehouse;
import com.skuad.inventory.domain.WarehouseType;
import org.springframework.data.jpa.domain.Specification;

/**
 * 창고 목록 검색 조건 (WH-API-02). Item의 ItemSpecifications와 같은 방식: 조건 하나 = 메서드 하나, 값이 없으면 "조건 없음".
 */
public final class WarehouseSpecifications {

    private static final char LIKE_ESCAPE = '\\';

    private WarehouseSpecifications() {
    }

    /** 검색어: 창고명 또는 코드에 포함, 대소문자 무시, %·_ 는 글자 그대로 */
    public static Specification<Warehouse> keywordContains(String keyword) {
        if (keyword == null) {
            return Specification.unrestricted();
        }
        String pattern = "%" + escapeLike(keyword.toLowerCase(Locale.ROOT)) + "%";
        return (root, query, cb) -> cb.or(
                cb.like(cb.lower(root.get("name")), pattern, LIKE_ESCAPE),
                cb.like(cb.lower(root.get("code")), pattern, LIKE_ESCAPE));
    }

    /** 유형: HQ·BRANCH, 없으면 조건 없음 */
    public static Specification<Warehouse> typeIs(String type) {
        if (type == null) {
            return Specification.unrestricted();
        }
        WarehouseType warehouseType = WarehouseType.valueOf(type);
        return (root, query, cb) -> cb.equal(root.get("type"), warehouseType);
    }

    /** 상태: ACTIVE → 활성만, INACTIVE → 비활성만, ALL → 조건 없음 */
    public static Specification<Warehouse> statusIs(String status) {
        return switch (status) {
            case "ACTIVE" -> (root, query, cb) -> cb.isTrue(root.get("active"));
            case "INACTIVE" -> (root, query, cb) -> cb.isFalse(root.get("active"));
            default -> Specification.unrestricted();
        };
    }

    /** LIKE에서 특별한 의미가 있는 \ % _ 앞에 이스케이프 문자를 붙인다. \ 를 가장 먼저 바꿔야 한다 */
    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
