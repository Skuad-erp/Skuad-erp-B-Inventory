package com.skuad.inventory.domain;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SourceType;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

/**
 * 창고 = 소속 명단 (FR-WH-01~04, FR-TN-01~02).
 * 지점 창고 코드가 곧 지점 사용자의 소속 코드다(D-02). 담당 본사 창고는 코드로만 들고 있다(DB FK가 존재를 보장).
 * 등록·수정(WH-API-01·04)·활성 전환(WH-API-05)은 아래 메서드로. 규칙 검사는 서비스에서 끝난 뒤 부른다.
 */
@Entity
@Table(name = "warehouse")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Warehouse {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 20, updatable = false)
    private String code;

    @Column(nullable = false, length = 50)
    private String name;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(nullable = false, updatable = false)
    private WarehouseType type;

    @Column(length = 200)
    private String address;

    /** 담당 본사 창고 코드. BRANCH만 있고 HQ는 null (DB 제약 ck_warehouse_supply) */
    @Column(length = 20)
    private String supplyWarehouseCode;

    @Column(nullable = false)
    private boolean active;

    @Version
    private long version;

    @CreationTimestamp(source = SourceType.DB)
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp(source = SourceType.DB)
    @Column(nullable = false)
    private Instant updatedAt;

    public boolean isBranch() {
        return type == WarehouseType.BRANCH;
    }

    /** 신규 창고는 활성(FR-WH-01). 값 검증은 서비스에서 끝난 뒤 부른다 */
    public static Warehouse create(String code, String name, WarehouseType type, String supplyWarehouseCode, String address) {
        Warehouse warehouse = new Warehouse();
        warehouse.code = code;
        warehouse.name = name;
        warehouse.type = type;
        warehouse.supplyWarehouseCode = supplyWarehouseCode;
        warehouse.address = address;
        warehouse.active = true;
        return warehouse;
    }

    /** 수정 가능한 칸만 바꾼다(FR-WH-03). 코드·유형은 바꿀 수 없다(D-09) */
    public void rename(String name) {
        this.name = name;
    }

    public void changeAddress(String address) {
        this.address = address;
    }

    /** 담당 본사 창고 변경(지점만). 활성 본사 창고인지는 서비스에서 확인한다 */
    public void changeSupplyWarehouse(String supplyWarehouseCode) {
        this.supplyWarehouseCode = supplyWarehouseCode;
    }

    /** 활성·비활성 전환(FR-WH-04). 비활성화 조건(재고 0, 담당 창고 아님, 도착 대기 없음)은 서비스에서 확인한다 */
    public void changeActive(boolean active) {
        this.active = active;
    }
}
