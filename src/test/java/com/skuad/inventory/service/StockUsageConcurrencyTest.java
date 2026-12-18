package com.skuad.inventory.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.BDDMockito.given;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.skuad.inventory.TestcontainersConfiguration;
import com.skuad.inventory.client.ItemClient;
import com.skuad.inventory.client.ItemClient.ItemData;
import com.skuad.inventory.client.SalesClient;
import com.skuad.inventory.client.SalesClient.ReplenishOutcome;
import com.skuad.inventory.domain.ItemUnit;
import com.skuad.inventory.dto.StockUsageRequest;
import com.skuad.inventory.global.error.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * 현장 사용 출고 동시성 (T-3, DEC-95 D-2). 진짜로 동시에 커밋해야 하므로 @Transactional을 붙이지 않고 끝나면 컨텍스트(DB)를 버린다.
 * dev 시연 계정(BR002, WH-BR-001). Item·Sales는 가짜(항상 활성, 자동 발주는 새 SO)
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "inventory.sales.replenish-retry-check-ms=3600000")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class StockUsageConcurrencyTest {

    @Autowired
    StockUsageService stockUsageService;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @MockitoBean
    ItemClient itemClient;

    @MockitoBean
    SalesClient salesClient;

    @BeforeEach
    void fakes() {
        given(itemClient.lookup(anyCollection())).willAnswer(invocation -> {
            Collection<String> skus = invocation.getArgument(0);
            return skus.stream().map(sku -> new ItemData(sku, "부품", "엔진/필터", ItemUnit.EA, 10, true,
                    OffsetDateTime.parse("2026-12-17T10:00:00+09:00"))).toList();
        });
        given(salesClient.autoReplenish(any())).willReturn(new ReplenishOutcome.Ordered("SO-2026-0900", true));
    }

    @Test
    void 같은_requestId를_동시에_4번_보내도_재고는_한_번만_줄고_모두_같은_번호를_받는다() throws Exception {
        String requestId = UUID.randomUUID().toString();
        List<String> numbers = runAtOnce(4, () -> stockUsageService.register(
                new StockUsageRequest(requestId, "WSH-FLU-2L", 3, "REPAIR", null), null).usageNo());

        assertThat(numbers).containsOnly(numbers.get(0));
        assertThat(stock("WH-BR-001", "WSH-FLU-2L")).isEqualTo(35);   // 38 − 3
        assertThat(count("SELECT count(*) FROM stock_usage WHERE request_id = '" + requestId + "'")).isEqualTo(1);
        assertHistoryMatchesStock();
    }

    @Test
    void 남은_재고보다_많은_출고가_동시에_오면_하나만_성공하고_재고는_음수가_되지_않는다() throws Exception {
        // 배터리 5개에 3개짜리 출고 두 건
        List<String> results = runAtOnce(2, () -> {
            try {
                stockUsageService.register(new StockUsageRequest(UUID.randomUUID().toString(), "BAT-12V-60", 3, "EXCHANGE", null), null);
                return "OK";
            } catch (BusinessException e) {
                return e.getErrorCode().code();
            }
        });

        assertThat(results).containsExactlyInAnyOrder("OK", "STOCK_INSUFFICIENT");
        assertThat(stock("WH-BR-001", "BAT-12V-60")).isEqualTo(2);
        assertHistoryMatchesStock();
    }

    private void assertHistoryMatchesStock() {
        assertThat(count("""
                SELECT count(*) FROM stock s
                WHERE s.current_qty <> COALESCE((SELECT sum(m.delta) FROM stock_movement m
                                                 WHERE m.warehouse_id = s.warehouse_id AND m.sku = s.sku), 0)""")).isZero();
    }

    private int stock(String warehouseCode, String sku) {
        Integer value = jdbcTemplate.queryForObject("""
                SELECT s.current_qty FROM stock s JOIN warehouse w ON w.id = s.warehouse_id
                WHERE w.code = ? AND s.sku = ?""", Integer.class, warehouseCode, sku);
        return value == null ? 0 : value;
    }

    private int count(String sql) {
        Integer value = jdbcTemplate.queryForObject(sql, Integer.class);
        return value == null ? 0 : value;
    }

    private static <T> List<T> runAtOnce(int threads, Callable<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return task.call();
                }));
            }
            ready.await(10, TimeUnit.SECONDS);
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
