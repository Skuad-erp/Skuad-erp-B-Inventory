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
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import com.skuad.inventory.TestcontainersConfiguration;
import com.skuad.inventory.domain.StockChangeType;
import com.skuad.inventory.domain.StockErrorCode;
import com.skuad.inventory.dto.StockChangeRequest;
import com.skuad.inventory.dto.StockChangeResponse;
import com.skuad.inventory.dto.StockChangeResultResponse;
import com.skuad.inventory.global.error.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;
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
    StockChangeResultService stockChangeResultService;

    @Autowired
    StockChangeVoidService stockChangeVoidService;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    TransactionTemplate transactionTemplate;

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

    @Test
    void 처리_중인_주문을_결과_조회하면_끝날_때까지_기다렸다가_APPLIED를_받는다() throws Exception {
        // 출고할 재고 행을 다른 트랜잭션이 잡고 있게 해서, 재고 변경이 "키는 저장했지만 아직 커밋 전"인 상태에 머물게 한다
        ExecutorService pool = Executors.newFixedThreadPool(3);
        CountDownLatch rowLocked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            Future<?> blocker = pool.submit(() -> transactionTemplate.execute(status -> {
                jdbcTemplate.query("""
                        SELECT s.current_qty FROM stock s JOIN warehouse w ON w.id = s.warehouse_id
                        WHERE w.code = 'WH-HQ-003' AND s.sku = 'ENG-OIL-5W30-1L' FOR UPDATE""", rs -> null);
                rowLocked.countDown();
                await(release);
                return null;
            }));
            assertThat(rowLocked.await(5, TimeUnit.SECONDS)).isTrue();

            Future<StockChangeResponse> shipping = pool.submit(() ->
                    stockChangeService.change(ship("SO-2026-0903", "WH-HQ-003", "WH-BR-053", "ENG-OIL-5W30-1L", 1)));
            // 고정 시간 대신 DB 잠금 표(pg_locks)를 보고 확인한다: 재고 변경이 키 단독 잠금을 잡았나
            waitUntil(() -> advisoryLocks("ExclusiveLock", true) == 1, "재고 변경이 키 잠금을 잡지 못함");
            Future<StockChangeResultResponse> checking = pool.submit(() ->
                    stockChangeResultService.getResult("SO-2026-0903", StockChangeType.SO_SHIP));
            // 결과 조회가 공유 잠금을 "기다리는 중"(granted = false)인가
            waitUntil(() -> advisoryLocks("ShareLock", false) == 1, "결과 조회가 키 잠금을 기다리지 않음");
            assertThat(checking.isDone()).as("처리 중에는 결과 조회가 기다려야 한다").isFalse();

            release.countDown();   // 재고 행을 놓아 준다 → 재고 변경 커밋 → 결과 조회가 이어서 답한다
            blocker.get(5, TimeUnit.SECONDS);
            assertThat(shipping.get(5, TimeUnit.SECONDS).replayed()).isFalse();
            StockChangeResultResponse result = checking.get(5, TimeUnit.SECONDS);
            assertThat(result.status()).isEqualTo(StockChangeResultResponse.Status.APPLIED);
            assertThat(result.result().lines()).hasSize(1);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void 재고_부족으로_거부된_주문은_결과_조회에서_NOT_APPLIED() {
        // 409면 키 저장까지 함께 롤백된다 → 조회 시점에는 NOT_APPLIED (최종 판단은 07 게시본 복구 규칙: 취소 전 같은 본문 재전송)
        assertThat(outcome(ship("SO-2026-0904", "WH-HQ-002", "WH-BR-038", "BRK-PAD-FR-001", 100)))
                .isEqualTo(StockErrorCode.STOCK_INSUFFICIENT.code());
        assertThat(stockChangeResultService.getResult("SO-2026-0904", StockChangeType.SO_SHIP).status())
                .isEqualTo(StockChangeResultResponse.Status.NOT_APPLIED);
    }

    /** pg_locks에서 advisory 잠금 수: mode = ExclusiveLock(단독)·ShareLock(공유), granted = 잡았나(true)·기다리나(false) */
    private int advisoryLocks(String mode, boolean granted) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND mode = ? AND granted = ?",
                Integer.class, mode, granted);
    }

    /** 조건이 참이 될 때까지 최대 5초 동안 50ms마다 다시 본다 */
    private static void waitUntil(BooleanSupplier condition, String failMessage) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError(failMessage);
            }
            Thread.sleep(50);
        }
    }

    /**
     * 방해꾼 스레드가 release 신호를 기다린다. 앞의 확인 두 번(waitUntil 각 최대 5초)보다 충분히 길게 잡아,
     * 확인이 끝나기 전에 행 잠금이 저절로 풀리지 않게 한다. 테스트가 실패해도 finally의 release와 shutdownNow로 풀린다
     */
    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 성공이면 "OK", 업무 오류면 오류 코드 */
    @Test
    void 반영_막기와_재고_변경이_동시에_오면_둘_중_하나로만_끝난다() throws Exception {
        // 같은 키의 막기와 출고를 여러 번 동시에: (출고 반영 + 막기는 APPLIED) 또는 (막기 VOIDED + 출고 409) 둘 중 하나만
        for (int i = 0; i < 5; i++) {
            String orderNo = "SO-2026-095" + i;
            List<String> results = runAtOnce(2, List.of(
                    () -> outcome(ship(orderNo, "WH-HQ-003", "WH-BR-001", "ENG-OIL-5W30-1L", 1)),
                    () -> "VOID:" + stockChangeVoidService.voidChange(orderNo, StockChangeType.SO_SHIP, "sales").status()));

            List<String> sorted = results.stream().sorted().toList();
            assertThat(sorted).isIn(List.of("OK", "VOID:APPLIED"),
                    List.of(StockErrorCode.STOCK_CHANGE_VOIDED.code(), "VOID:VOIDED"));
            int changes = count("SELECT count(*) FROM stock_change WHERE order_no = '" + orderNo + "'");
            int voids = count("SELECT count(*) FROM stock_change_void WHERE order_no = '" + orderNo + "'");
            assertThat(changes + voids).isEqualTo(1);
        }
        assertThat(count("""
                SELECT count(*) FROM stock s
                WHERE s.current_qty <> COALESCE((SELECT sum(m.delta) FROM stock_movement m
                                                 WHERE m.warehouse_id = s.warehouse_id AND m.sku = s.sku), 0)""")).isZero();
    }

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
