package com.skuad.inventory.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.BDDMockito.given;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.skuad.inventory.TestcontainersConfiguration;
import com.skuad.inventory.client.ItemClient;
import com.skuad.inventory.client.ItemClient.ItemData;
import com.skuad.inventory.domain.ItemUnit;
import com.skuad.inventory.dto.StockAdjustmentRequest;
import com.skuad.inventory.global.error.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * 재고 조정 동시성 (AC-09, FR-AD-04, T-3). 진짜로 동시에 커밋해야 하므로 @Transactional을 붙이지 않고,
 * 끝나면 컨텍스트(와 테스트 DB)를 버린다(@DirtiesContext). Item 원본은 가짜(항상 활성)
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class StockAdjustmentConcurrencyTest {

    @Autowired
    StockAdjustmentService stockAdjustmentService;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @MockitoBean
    ItemClient itemClient;

    @BeforeEach
    void itemsAreActive() {
        given(itemClient.lookup(anyCollection())).willAnswer(invocation -> {
            Collection<String> skus = invocation.getArgument(0);
            return skus.stream().map(sku -> new ItemData(sku, "부품", "엔진/오일", ItemUnit.EA, 10, true,
                    OffsetDateTime.parse("2026-12-17T10:00:00+09:00"))).toList();
        });
    }

    @Test
    void 같은_version으로_동시에_조정하면_하나만_성공하고_나머지는_409() throws Exception {
        // 부산 창고(WH-HQ-002) 엔진오일 1L, version 0에서 감소 1개짜리 4건이 동시에
        List<String> results = runAtOnce(4, () -> outcome(request("WH-HQ-002", "ENG-OIL-5W30-1L", "DECREASE", 1, 0L)));

        assertThat(results).filteredOn("OK"::equals).hasSize(1);
        assertThat(results).filteredOn("STOCK_VERSION_CONFLICT"::equals).hasSize(3);
        assertThat(version("WH-HQ-002", "ENG-OIL-5W30-1L")).isEqualTo(1);
        assertThat(count("""
                SELECT count(*) FROM stock_adjustment a JOIN warehouse w ON w.id = a.warehouse_id
                WHERE w.code = 'WH-HQ-002' AND a.sku = 'ENG-OIL-5W30-1L'""")).isEqualTo(1);
        assertHistoryMatchesStock();
    }

    @Test
    void 없는_재고_행을_동시에_처음_만들면_하나만_성공하고_나머지는_409() throws Exception {
        // WPR-BLD-22는 어느 창고에도 재고 행이 없다 → version null로 4건 동시에
        List<String> results = runAtOnce(4, () -> outcome(request("WH-HQ-003", "WPR-BLD-22", "INCREASE", 3, null)));

        assertThat(results).filteredOn("OK"::equals).hasSize(1);
        assertThat(results).filteredOn("STOCK_VERSION_CONFLICT"::equals).hasSize(3);
        assertThat(count("""
                SELECT s.current_qty FROM stock s JOIN warehouse w ON w.id = s.warehouse_id
                WHERE w.code = 'WH-HQ-003' AND s.sku = 'WPR-BLD-22'""")).isEqualTo(3);
        assertHistoryMatchesStock();
    }

    @Test
    void 서로_다른_재고의_동시_조정은_모두_성공하고_조정번호가_겹치지_않는다() throws Exception {
        List<Callable<String>> tasks = new ArrayList<>();
        for (String sku : List.of("ENG-OIL-5W30-4L", "ENG-OIL-0W20-4L", "BRK-PAD-FR-001", "IGN-COIL-V6-01")) {
            tasks.add(() -> stockAdjustmentService.adjust(request("WH-HQ-001", sku, "STOCKTAKE", 7, version("WH-HQ-001", sku)), null)
                    .adjustmentNo());
        }
        List<String> numbers = runAtOnce(tasks);

        assertThat(numbers).doesNotHaveDuplicates().allMatch(no -> no.matches("ADJ-\\d{4}-\\d{4}"));
        assertHistoryMatchesStock();
    }

    // ===== 도우미 =====

    private String outcome(StockAdjustmentRequest request) {
        try {
            stockAdjustmentService.adjust(request, null);
            return "OK";
        } catch (BusinessException e) {
            return e.getErrorCode().code();
        }
    }

    private static StockAdjustmentRequest request(String warehouseCode, String sku, String type, int quantity, Long version) {
        String reason = "STOCKTAKE".equals(type) ? "STOCKTAKE" : "DAMAGED";
        return new StockAdjustmentRequest(sku, warehouseCode, type, quantity, reason, null, version);
    }

    /** 이동 이력 합계 = 현재고 (NFR-09) */
    private void assertHistoryMatchesStock() {
        assertThat(count("""
                SELECT count(*) FROM stock s
                WHERE s.current_qty <> COALESCE((SELECT sum(m.delta) FROM stock_movement m
                                                 WHERE m.warehouse_id = s.warehouse_id AND m.sku = s.sku), 0)""")).isZero();
    }

    private Long version(String warehouseCode, String sku) {
        return jdbcTemplate.query("""
                SELECT s.version FROM stock s JOIN warehouse w ON w.id = s.warehouse_id WHERE w.code = ? AND s.sku = ?""",
                (rs, row) -> rs.getLong(1), warehouseCode, sku).stream().findFirst().orElse(null);
    }

    private int count(String sql) {
        Integer value = jdbcTemplate.queryForObject(sql, Integer.class);
        return value == null ? 0 : value;
    }

    private static <T> List<T> runAtOnce(int threads, Callable<T> task) throws Exception {
        List<Callable<T>> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            tasks.add(task);
        }
        return runAtOnce(tasks);
    }

    /** 모든 작업이 준비될 때까지 출발선에서 기다렸다가 한꺼번에 출발 */
    private static <T> List<T> runAtOnce(List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) {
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
