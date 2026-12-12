package com.skuad.inventory.global.security;

/** 사용자 역할과 역할별 소속 유형 (User/Auth UserRole과 같은 값) */
public enum UserRole {
    ADMIN,
    HQ_MANAGER,
    HQ_STAFF,
    BRANCH_MANAGER,
    BRANCH_STAFF;

    /** 본사 3역할 */
    public static final String[] HQ = {"ADMIN", "HQ_MANAGER", "HQ_STAFF"};

    /** 관리 권한(ADMIN·HQ_MANAGER): 창고 등록·수정·활성 전환, 안전재고 수정, 재고 조정 (05 API 목록 "관리 권한") */
    public static final String[] MANAGER = {"ADMIN", "HQ_MANAGER"};

    public String tenancyType() {
        return switch (this) {
            case ADMIN, HQ_MANAGER, HQ_STAFF -> "HQ";
            case BRANCH_MANAGER, BRANCH_STAFF -> "BRANCH";
        };
    }
}
