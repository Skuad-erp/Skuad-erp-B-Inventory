package com.skuad.inventory.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.skuad.inventory.TestcontainersConfiguration;
import com.skuad.inventory.domain.StockErrorCode;
import com.skuad.inventory.dto.StockChangeRequest;
import com.skuad.inventory.dto.StockChangeResponse;
import com.skuad.inventory.global.error.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

/**
 * 재고 변경 동시성 (AC-06, FR-IF-03 동시 요청).
 * 진짜로 동시에 커밋해야 하므로 @Transactional을 붙이지 않는다 → 테스트가 DB를 실제로 바꾼다.
 * @DirtiesContext(AFTER_CLASS): 이 클래스가 끝나면 Spring 컨텍스트(와 그 안의 테스트 DB 컨테이너)를 버려서,
 * 뒤에 도는 다른 테스트는 깨끗한 시드 DB를 새로 받는다.
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class StockChangeConcurrencyTest {

    @Autowired
    StockChangeService stockChangeService;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Test
    void 같은_키를_동시에_8번_보내도_재고는_한_번만_바뀌고_나머지는_처음_결과를_받는다() throws Exception {
        StockChangeRequest request = ship("SO-2026-0900", "WH-HQ-001", "WH-BR-001", "ENG-OIL-5W30-1L", 10);   // 서울 엔진오일 245

        List<StockChangeResponse> responses = runAtOnce(8, () -> stockChangeService.change(request));

        assertThat(responses).filteredOn(StockChangeResponse::replayed).hasSize(7);
        assertThat(stock("WH-HQ-001", "ENG-OIL-5W30-1L")).isEqualTo(235);
        assertThat(count("SELECT count(*) FROM stock_movement WHERE source_no = 'SO-2026-0900'")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM stock_change WHERE order_no = 'SO-2026-0900'")).isEqualTo(1);
    }

    @Test
    void 남은_재고보다_많은_출고가_동시에_오면_하나만_성공하고_재고는_음수가_되지_않는다() throws Exception {
        // AC-06: 부산 브레이크 패드 4개에 3개짜리 출고 두 건이 동시에 → 하나는 409
        List<String> results = runAtOnce(2, List.of(
                () -> outcome(ship("SO-2026-0901", "WH-HQ-002", "WH-BR-038", "BRK-PAD-FR-001", 3)),
                () -> outcome(ship("SO-2026-0902", "WH-HQ-002", "WH-BR-038", "BRK-PAD-FR-001", 3))));

        assertThat(results).containsExactlyInAnyOrder("OK", StockErrorCode.STOCK_INSUFFICIENT.code());
        assertThat(stock("WH-HQ-002", "BRK-PAD-FR-001")).isEqualTo(1);
        assertThat(count("""
                SELECT count(*) FROM stock s
                WHERE s.current_qty <> COALESCE((SELECT sum(m.delta) FROM stock_movement m
                                                 WHERE m.warehouse_id = s.warehouse_id AND m.sku = s.sku), 0)""")).isZero();
    }

    /** 성공이면 "OK", 업무 오류면 오류 코드 */
    private String outcome(StockChangeRequest request) {
        try {
            stockChangeService.change(request);
            return "OK";
        } catch (BusinessException e) {
            return e.getErrorCode().code();
        }
    }

    /** 같은 작업을 n개 스레드에서 동시에 */
    private <T> List<T> runAtOnce(int threads, Callable<T> task) throws Exception {
        List<Callable<T>> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            tasks.add(task);
        }
        return runAtOnce(threads, tasks);
    }

    /** 모든 스레드를 출발선(latch)에 세워 두었다가 한꺼번에 출발시키고, 결과를 모은다 */
    private <T> List<T> runAtOnce(int threads, List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startLine = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) {
                futures.add(pool.submit(() -> {
                    startLine.await();
                    return task.call();
                }));
            }
            startLine.countDown();   // 출발!
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get());   // 스레드 안에서 난 예외는 여기서 다시 던져진다
            }
            return results;
        } finally {
            pool.shutdown();
        }
    }

    private StockChangeRequest ship(String orderNo, String from, String to, String sku, int quantity) {
        return new StockChangeRequest("SO_SHIP", orderNo, from, to, LocalDate.of(2026, 12, 15),
                new StockChangeRequest.Actor("HQ002", "박철수"),
                List.of(new StockChangeRequest.Line(1, sku, quantity)));
    }

    private Integer stock(String warehouseCode, String sku) {
        return jdbcTemplate.queryForObject("""
                SELECT s.current_qty FROM stock s JOIN warehouse w ON w.id = s.warehouse_id
                WHERE w.code = ? AND s.sku = ?""", Integer.class, warehouseCode, sku);
    }

    private Integer count(String sql) {
        return jdbcTemplate.queryForObject(sql, Integer.class);
    }
}
