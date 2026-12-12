package com.skuad.inventory.global.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

/** 로그인 사용자와 소속 범위(NFR-05): 본사는 모든 창고, 지점은 자기 지점 창고만 */
class LoginUserTest {

    @Test
    void 토큰_클레임에서_사번_이름_역할_소속을_꺼낸다() {
        LoginUser user = LoginUser.from(token("BR002", "정민수", "BRANCH_STAFF", "WH-BR-001"));

        assertThat(user.employeeNumber()).isEqualTo("BR002");
        assertThat(user.name()).isEqualTo("정민수");
        assertThat(user.role()).isEqualTo(UserRole.BRANCH_STAFF);
        assertThat(user.tenancyCode()).isEqualTo("WH-BR-001");
        assertThat(user.isHeadquarters()).isFalse();
    }

    @Test
    void 본사는_모든_창고_지점은_자기_지점_창고만_볼_수_있다() {
        LoginUser hq = LoginUser.from(token("HQ002", "박철수", "HQ_STAFF", "HQ"));
        LoginUser branch = LoginUser.from(token("BR002", "정민수", "BRANCH_STAFF", "WH-BR-001"));

        assertThat(hq.canAccessWarehouse("WH-HQ-001")).isTrue();
        assertThat(hq.canAccessWarehouse("WH-BR-038")).isTrue();
        assertThat(branch.canAccessWarehouse("WH-BR-001")).isTrue();
        assertThat(branch.canAccessWarehouse("WH-BR-038")).isFalse();
        assertThat(branch.canAccessWarehouse("WH-HQ-001")).isFalse();
    }

    private static Jwt token(String employeeNumber, String name, String role, String tenancyCode) {
        return Jwt.withTokenValue("test").header("alg", "RS256")
                .subject(employeeNumber).claim("name", name).claim("role", role)
                .claim("tenancy_code", tenancyCode)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60))
                .build();
    }
}
