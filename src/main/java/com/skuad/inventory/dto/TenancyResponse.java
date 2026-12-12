package com.skuad.inventory.dto;

import com.skuad.inventory.domain.TenancyType;
import com.skuad.inventory.domain.Warehouse;

/** 소속 한 건: IV-API-05 소속 확인 응답(07 게시본)과 TN-API-01 소속 목록의 항목. 비활성 지점도 active false로 돌려준다 */
public record TenancyResponse(String code, TenancyType type, String name, boolean active) {

    public static final String HQ_CODE = "HQ";
    private static final TenancyResponse HEADQUARTERS = new TenancyResponse(HQ_CODE, TenancyType.HQ, "본사", true);

    public static TenancyResponse headquarters() {
        return HEADQUARTERS;
    }

    public static TenancyResponse branch(Warehouse branch) {
        return new TenancyResponse(branch.getCode(), TenancyType.BRANCH, branch.getName(), branch.isActive());
    }
}
