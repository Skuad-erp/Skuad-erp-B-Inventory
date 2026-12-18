package com.skuad.inventory.domain;

import com.skuad.inventory.global.security.LoginUser;
import com.skuad.inventory.global.security.UserRole;

/** 서비스를 직접 부르는 테스트용 로그인 사용자 */
public final class UserRoleFixture {

    private UserRoleFixture() {
    }

    public static LoginUser branchStaff(String warehouseCode) {
        return new LoginUser("BR900", "테스트 직원", UserRole.BRANCH_STAFF, warehouseCode);
    }
}
