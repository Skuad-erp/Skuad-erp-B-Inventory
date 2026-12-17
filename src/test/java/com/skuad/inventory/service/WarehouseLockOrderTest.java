package com.skuad.inventory.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import com.skuad.inventory.TestcontainersConfiguration;
import com.skuad.inventory.domain.WarehouseErrorCode;
import com.skuad.inventory.dto.StockChangeRequest;
import com.skuad.inventory.dto.WarehouseCreateRequest;
import com.skuad.inventory.global.error.BusinessException;
import com.skuad.inventory.global.error.CommonErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 창고 비활성화와 다른 쓰기의 순서 (ERD 5.1·5.2·5.3, PR #23 리뷰, 업무 목록 IV10).
 * 비활성화가 창고 행을 쓰기 잠금으로 잡고 있는 동안(방해꾼 트랜잭션), PO 입고·SO 출고·지점 등록이 그 행을 공유 잠금으로 읽으려다
 * 기다리는지 보고, 비활성화가 커밋되면 비활성을 보고 거절되는지 확인한다.
 * 잠금이 없던 예전 코드라면 기다리지 않고 바로 성공해서 이 테스트가 실패한다.
 * 진짜 커밋이 필요해 @Transactional을 붙이지 않고, 끝나면 컨텍스트(테스트 DB)를 버린다(StockChangeConcurrencyTest와 같음).
 */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WarehouseLockOrderTest {

    @Autowired
    StockChangeService stockChangeService;

    @Autowired
    WarehouseService warehouseService;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    TransactionTemplate transactionTemplate;

    @Test
    void 비활성화_중인_본사_창고로_PO_입고가_오면_기다렸다가_WAREHOUSE_INACTIVE() throws Exception {
        Future<Object> receiving = whileDeactivating("WH-HQ-004", () -> stockChangeService.change(new StockChangeRequest(
                "PO_RECEIVE", "PO-2026-0950", "WH-HQ-004", null, LocalDate.of(2026, 12, 15),
                new StockChangeRequest.Actor("HQ002", "박철수"), List.of(new StockChangeRequest.Line(1, "ENG-OIL-5W30-1L", 5)))));

        assertThatThrownBy(() -> unwrap(receiving))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getErrorCode()).isEqualTo(WarehouseErrorCode.WAREHOUSE_INACTIVE));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM stock_change WHERE order_no = 'PO-2026-0950'", Integer.class))
                .isZero();
    }

    @Test
    void 비활성화_중인_지점으로_SO_출고가_오면_기다렸다가_WAREHOUSE_INACTIVE이고_재고는_그대로() throws Exception {
        // FR-SO-13·ERD 5.2: 출고는 수령 지점 행을 공유 잠금으로 읽어 지점 비활성화(행 쓰기 잠금)가 끝날 때까지 기다리고,
        // 비활성화가 커밋되면 비활성 지점을 보고 출고 전체를 거절한다(본사 재고를 빼지 않음)
        Integer before = headquartersStock();
        Future<Object> shipping = whileDeactivating("WH-BR-003", () -> stockChangeService.change(new StockChangeRequest(
                "SO_SHIP", "SO-2026-0950", "WH-HQ-001", "WH-BR-003", LocalDate.of(2026, 12, 17),
                new StockChangeRequest.Actor("HQ002", "박철수"), List.of(new StockChangeRequest.Line(1, "BRK-PAD-FR-001", 1)))));

        assertThatThrownBy(() -> unwrap(shipping))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getErrorCode()).isEqualTo(WarehouseErrorCode.WAREHOUSE_INACTIVE));
        assertThat(headquartersStock()).isEqualTo(before);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM stock_change WHERE order_no = 'SO-2026-0950'", Integer.class))
                .isZero();
    }

    @Test
    void 비활성화_중인_본사_창고를_담당으로_지점을_등록하면_기다렸다가_400() throws Exception {
        warehouseService.create(new WarehouseCreateRequest("WH-HQ-007", "테스트 창고", "HQ", null, null));

        Future<Object> creating = whileDeactivating("WH-HQ-007", () -> warehouseService.create(
                new WarehouseCreateRequest("WH-BR-087", "테스트 지점", "BRANCH", "WH-HQ-007", null)));

        assertThatThrownBy(() -> unwrap(creating))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getErrorCode()).isEqualTo(CommonErrorCode.VALIDATION_ERROR));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM warehouse WHERE code = 'WH-BR-087'", Integer.class))
                .isZero();
    }

    /**
     * 방해꾼 트랜잭션이 창고 행을 비활성으로 바꾸고(행 쓰기 잠금) 커밋하지 않은 채 기다리는 동안 task를 시작한다.
     * task가 잠금을 "기다리는 중"인지 pg_stat_activity로 확인한 뒤 방해꾼을 커밋하고, task의 결과를 돌려준다.
     * 테스트가 끝나면 창고를 다시 활성으로 돌려 놓는다
     */
    private Future<Object> whileDeactivating(String warehouseCode, ThrowingSupplier task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch rowLocked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            Future<?> deactivating = pool.submit(() -> transactionTemplate.execute(status -> {
                jdbcTemplate.update("UPDATE warehouse SET active = false WHERE code = ?", warehouseCode);
                rowLocked.countDown();
                await(release);
                return null;
            }));
            assertThat(rowLocked.await(5, TimeUnit.SECONDS)).isTrue();

            Future<Object> result = pool.submit(task::get);
            waitUntil(() -> lockWaiters() == 1, "창고 행 잠금을 기다리지 않음(공유 잠금 없이 읽음)");
            assertThat(result.isDone()).as("비활성화가 끝날 때까지 기다려야 한다").isFalse();

            release.countDown();   // 비활성화 커밋 → 기다리던 작업이 비활성을 보고 거절
            deactivating.get(5, TimeUnit.SECONDS);
            try {
                result.get(5, TimeUnit.SECONDS);
            } catch (ExecutionException ignored) {
                // 결과(예외 포함)는 호출한 쪽에서 unwrap으로 본다
            }
            return result;
        } finally {
            release.countDown();
            pool.shutdownNow();
            jdbcTemplate.update("UPDATE warehouse SET active = true WHERE code = ?", warehouseCode);
        }
    }

    /** 출고하는 본사 창고(서울)의 브레이크 패드 현재고 */
    private Integer headquartersStock() {
        return jdbcTemplate.queryForObject("""
                SELECT s.current_qty FROM stock s JOIN warehouse w ON w.id = s.warehouse_id
                WHERE w.code = 'WH-HQ-001' AND s.sku = 'BRK-PAD-FR-001'""", Integer.class);
    }

    /** 이 DB에서 잠금을 기다리는 세션 수 */
    private int lockWaiters() {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'",
                Integer.class);
    }

    private static Object unwrap(Future<Object> future) throws Throwable {
        try {
            return future.get(5, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw e.getCause();
        }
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

    /** 방해꾼은 release 신호를 기다린다. 확인(최대 5초)보다 길게 잡고, 실패해도 finally에서 풀린다 */
    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @FunctionalInterface
    private interface ThrowingSupplier {
        Object get() throws Exception;
    }
}
