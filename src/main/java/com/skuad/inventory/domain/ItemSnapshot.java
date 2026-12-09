package com.skuad.inventory.domain;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 부품 조회용 사본 (D-11). 원본은 Item 서비스이고, Inventory는 재고 목록·이력의 품목 정보와 기본 안전재고를 여기서 읽는다.
 * 지금은 조회만 한다. 사본 반영(IV-API-06)은 사본 수신 이슈(간트 3.4.3)에서 메서드를 더한다.
 */
@Entity
@Table(name = "item_snapshot")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ItemSnapshot {

    @Id
    @Column(length = 50)
    private String sku;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, length = 50)
    private String category;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    @Column(nullable = false)
    private ItemUnit unit;

    /** 부품 기본 안전재고. 재고 행의 창고별 값이 비어 있으면 이 값을 쓴다(D-21) */
    @Column(nullable = false)
    private int defaultSafetyStock;

    @Column(nullable = false)
    private boolean active;

    /** Item 원본의 수정 시각. 이보다 오래된 동기화는 무시한다(FR-IF-07) */
    @Column(nullable = false)
    private Instant sourceUpdatedAt;

    @Column(nullable = false)
    private Instant syncedAt;
}
