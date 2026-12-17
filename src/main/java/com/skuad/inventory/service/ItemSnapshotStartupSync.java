package com.skuad.inventory.service;

import com.skuad.inventory.client.ItemClient;
import com.skuad.inventory.client.ItemClient.ItemPage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 기동 맞춤 (FR-IT-11): Inventory가 다 뜬 뒤(시드 적재 다음) Item 전체 목록(IT-API-09)으로 부품 사본을 맞춘다.
 * Item이 죽어 있어도 Inventory 기동은 계속한다(경고 로그만, DEC-113). 빠진 사본은 재고 변경 때 원본 보충으로 채워진다.
 * 기동을 늦추지 않게 별도 스레드에서 돈다. inventory.item.sync-on-startup=false면 끈다(dev 기본, Item 없이 로컬 개발)
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ItemSnapshotStartupSync {

    /** IT-API-09 한 번에 받는 수(최대 500) */
    public static final int PAGE_SIZE = 500;

    private final ItemClient itemClient;
    private final ItemSnapshotService itemSnapshotService;

    @Value("${inventory.item.sync-on-startup:true}")
    private boolean enabled;

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        if (enabled) {
            Thread thread = new Thread(this::syncAll, "item-snapshot-startup-sync");
            thread.setDaemon(true);
            thread.start();
        }
    }

    /** 전체 페이지를 돌며 사본을 맞춘다. 실패하면 경고만 남기고 끝낸다 */
    public void syncAll() {
        try {
            int page = 1;
            int received = 0;
            int applied = 0;
            ItemPage result;
            do {
                result = itemClient.listAll(page, PAGE_SIZE);
                for (ItemClient.ItemData item : result.items()) {
                    received++;
                    if (itemSnapshotService.save(item)) {
                        applied++;
                    }
                }
                page++;
            } while (page <= result.totalPages());
            log.info("부품 사본 기동 맞춤: 받은 부품 {}건, 바뀐 사본 {}건", received, applied);
        } catch (ItemClient.ItemUnavailableException e) {
            log.warn("부품 사본 기동 맞춤 실패(기동은 계속): Item 전체 목록을 부를 수 없음", e);
        }
    }
}
