package com.skuad.inventory.global.security;

import org.springframework.security.oauth2.jwt.Jwt;

/**
 * 검증된 사용자 토큰에서 꺼낸 로그인 사용자. 이력 실행자(사번·이름)와 소속 범위 검사에 쓴다.
 * 컨트롤러에서 {@code @AuthenticationPrincipal Jwt}를 받아 {@link #from(Jwt)}으로 만든다.
 * 토큰 검사(UserJwtValidator)를 통과한 뒤라 클레임은 모두 있다고 본다.
 */
public record LoginUser(String employeeNumber, String name, UserRole role, String tenancyCode) {

    public static LoginUser from(Jwt token) {
        return new LoginUser(
                token.getSubject(),
                token.getClaimAsString("name"),
                UserRole.valueOf(token.getClaimAsString("role")),
                token.getClaimAsString("tenancy_code"));
    }

    /** 본사 3역할(ADMIN·HQ_MANAGER·HQ_STAFF) */
    public boolean isHeadquarters() {
        return "HQ".equals(role.tenancyType());
    }

    /**
     * 이 창고의 데이터를 볼 수 있나(NFR-05 소속 범위): 본사는 모든 창고, 지점은 자기 지점 창고(= 소속 코드)만.
     * 범위 밖이면 각 API가 자기 404 오류 코드로 응답한다(존재 여부를 드러내지 않음)
     */
    public boolean canAccessWarehouse(String warehouseCode) {
        return isHeadquarters() || tenancyCode.equals(warehouseCode);
    }
}
