package com.skuad.inventory.global.seed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.skuad.inventory.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/** 시드: 창고 85, 부품 사본 42, 재고 801, 초기 원장 752 (dev 프로파일) */
@SpringBootTest
@ActiveProfiles("dev")
@Import(TestcontainersConfiguration.class)
class InventorySeedRunnerTest {

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    InventorySeedRunner inventorySeedRunner;

    @Test
    void 창고_85개가_적재되고_지점은_모두_담당_본사_창고가_있다() {
        assertThat(count("SELECT count(*) FROM warehouse")).isEqualTo(85);
        assertThat(count("SELECT count(*) FROM warehouse WHERE type = 'HQ'")).isEqualTo(5);
        assertThat(count("SELECT count(*) FROM warehouse WHERE type = 'BRANCH' AND supply_warehouse_code IS NOT NULL")).isEqualTo(80);
        assertThat(jdbcTemplate.queryForList("SELECT code FROM warehouse WHERE NOT active", String.class))
                .containsExactly("WH-BR-016");
    }

    @Test
    void 부품_사본_42종은_원본_수정_시각이_옛날이라_실제_동기화가_항상_이긴다() {
        assertThat(count("SELECT count(*) FROM item_snapshot")).isEqualTo(42);
        assertThat(count("SELECT count(*) FROM item_snapshot WHERE source_updated_at < TIMESTAMPTZ '2001-01-01 00:00:00+00'")).isEqualTo(42);
    }

    @Test
    void 재고_801행과_현재고가_양수인_752행의_초기_원장이_적재된다() {
        assertThat(count("SELECT count(*) FROM stock")).isEqualTo(801);
        assertThat(count("SELECT count(*) FROM stock_movement")).isEqualTo(752);
        assertThat(count("SELECT count(*) FROM stock_movement WHERE source_type = 'SEED' AND reason = 'INITIAL_STOCK' AND actor_employee_no = 'SYSTEM'")).isEqualTo(752);

        var row = jdbcTemplate.queryForMap("""
                SELECT s.current_qty, s.safety_stock, s.location FROM stock s JOIN warehouse w ON w.id = s.warehouse_id
                WHERE w.code = 'WH-HQ-001' AND s.sku = 'ENG-OIL-5W30-1L'""");
        assertThat(row).containsEntry("current_qty", 245).containsEntry("safety_stock", 50).containsEntry("location", "A-3-12");
    }

    @Test
    void 원장_합계가_모든_재고_행의_현재고와_같다() {
        assertThat(count("""
                SELECT count(*) FROM stock s
                WHERE s.current_qty <> COALESCE((SELECT sum(m.delta) FROM stock_movement m
                                                 WHERE m.warehouse_id = s.warehouse_id AND m.sku = s.sku), 0)""")).isZero();
    }

    @Test
    void 다시_실행해도_건수가_그대로다() throws Exception {
        inventorySeedRunner.run(new DefaultApplicationArguments());

        assertThat(count("SELECT count(*) FROM warehouse")).isEqualTo(85);
        assertThat(count("SELECT count(*) FROM item_snapshot")).isEqualTo(42);
        assertThat(count("SELECT count(*) FROM stock")).isEqualTo(801);
        assertThat(count("SELECT count(*) FROM stock_movement")).isEqualTo(752);
    }

    @Test
    @Transactional
    void 재고만_비고_초기_원장이_남아_있으면_다시_실행해도_기초_원장을_또_쌓지_않는다() throws Exception {
        jdbcTemplate.update("DELETE FROM stock");

        inventorySeedRunner.run(new DefaultApplicationArguments());

        assertThat(count("SELECT count(*) FROM stock")).isZero();
        assertThat(count("SELECT count(*) FROM stock_movement WHERE source_type = 'SEED'")).isEqualTo(752);
    }

    @Test
    @Transactional
    void 재고는_비고_초기_원장_없이_조정_원장만_남아_있어도_기초_재고를_얹지_않는다() throws Exception {
        // 데모 시드를 받은 적 없는 DB에 운영 원장(조정)만 남고 재고가 비워진 상태를 만든다 (TRUNCATE는 행 트리거를 타지 않고, 테스트 끝에 롤백된다)
        jdbcTemplate.execute("TRUNCATE stock, stock_movement");
        jdbcTemplate.update("""
                INSERT INTO stock_adjustment (adjustment_no, warehouse_id, sku, adjust_type, requested_qty,
                                              before_qty, after_qty, reason, actor_employee_no, actor_name)
                SELECT 'ADJ-2026-0001', id, 'ENG-OIL-5W30-1L', 'INCREASE', 5, 0, 5, 'MISSING_INBOUND', 'HQ001', '테스트'
                FROM warehouse WHERE code = 'WH-HQ-001'""");
        jdbcTemplate.update("""
                INSERT INTO stock_movement (warehouse_id, sku, delta, qty_after, movement_type, reason,
                                            source_type, source_no, adjustment_id, actor_employee_no, actor_name)
                SELECT warehouse_id, sku, 5, 5, 'ADJUST', 'MISSING_INBOUND', 'ADJ', adjustment_no, id, actor_employee_no, actor_name
                FROM stock_adjustment WHERE adjustment_no = 'ADJ-2026-0001'""");

        inventorySeedRunner.run(new DefaultApplicationArguments());

        assertThat(count("SELECT count(*) FROM stock")).isZero();
        assertThat(count("SELECT count(*) FROM stock_movement")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM stock_movement WHERE source_type = 'SEED'")).isZero();
    }

    @Test
    void 같은_창고_부품의_초기_원장은_DB가_두_번_받지_않는다() {
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO stock_movement (warehouse_id, sku, delta, qty_after, movement_type, reason,
                                            source_type, actor_employee_no, actor_name)
                SELECT warehouse_id, sku, delta, qty_after, movement_type, reason, source_type, actor_employee_no, actor_name
                FROM stock_movement WHERE source_type = 'SEED' LIMIT 1"""))
                .hasMessageContaining("uk_mv_seed_once");
    }

    @Test
    void 이동_원장은_수정할_수_없다() {
        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE stock_movement SET memo = 'x'"))
                .hasMessageContaining("append-only");
    }

    private Integer count(String sql) {
        return jdbcTemplate.queryForObject(sql, Integer.class);
    }
}
