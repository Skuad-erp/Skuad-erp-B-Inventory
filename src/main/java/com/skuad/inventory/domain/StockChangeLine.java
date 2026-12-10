package com.skuad.inventory.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 재고 변경의 라인 한 줄 (stock_change_line). 재고 변경(StockChange)에 딸린 값이라 따로 id를 두지 않는다 */
@Embeddable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StockChangeLine {

    @Column(name = "line_no", nullable = false)
    private int lineNo;

    @Column(nullable = false, length = 50)
    private String sku;

    @Column(nullable = false)
    private int quantity;

    /** 처리 후 대상 창고 현재고. 수량 0으로 건너뛴 라인(SO 도착)은 null */
    private Integer quantityAfter;

    StockChangeLine(int lineNo, String sku, int quantity, Integer quantityAfter) {
        this.lineNo = lineNo;
        this.sku = sku;
        this.quantity = quantity;
        this.quantityAfter = quantityAfter;
    }
}
