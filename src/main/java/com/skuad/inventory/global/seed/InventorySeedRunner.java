package com.skuad.inventory.global.seed;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Inventory 시드 적재 (ERD §7, NFR-08, D-14).
 * 1) 창고 85: 모든 프로파일. 본사를 먼저 넣는다(지점이 담당 본사 창고를 참조)
 * 2) 부품 사본 42: 모든 프로파일. 재고보다 먼저(stock.sku → item_snapshot FK)
 * 3) 재고 801 + 초기 원장 752: demo-enabled(dev)일 때만. 재고와 이동 원장이 둘 다 비어 있을 때만 한 번에 넣는다
 * 4) 6개월 이동 이력(DemoHistorySeeder): 3)과 같은 조건에 history-enabled까지 켜져 있을 때만. 이때 초기 원장은 6/1로 기록한다.
 *    재고 변경·반영 막기·조정·현장 사용 기록이 하나라도 있으면 이력은 넣지 않는다(남은 기록과 같은 번호를 덮지 않게, PR #43 리뷰)
 * 몇 번 재기동해도 결과가 같다(이미 있는 창고·부품은 건너뛰고, 재고나 이동 원장이 있으면 재고·원장은 통째로 건너뜀).
 * 하나라도 실패하면 전부 롤백한다(CSV 읽기 실패 같은 checked 예외 포함).
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "inventory.seed", name = "enabled", havingValue = "true")
public class InventorySeedRunner implements ApplicationRunner {

    private static final String WAREHOUSE_HEADER = "code,name,type,address,supply_warehouse_code,active";
    private static final String ITEM_HEADER = "sku,name,category,unit,safety_stock,unit_price,active";
    private static final String STOCK_HEADER = "sku,warehouse_code,current_stock,reserved_stock,safety_stock,location";

    private static final String INSERT_WAREHOUSE = """
            INSERT INTO warehouse (code, name, type, address, supply_warehouse_code, active)
            VALUES (?, ?, CAST(? AS warehouse_type), ?, ?, ?)
            ON CONFLICT (code) DO NOTHING
            """;

    /** 시드 사본의 원본 수정 시각은 아주 옛날로 둔다 → Item이 보내는 진짜 사본(IV-API-06)이 항상 이긴다 */
    private static final String INSERT_SNAPSHOT = """
            INSERT INTO item_snapshot (sku, name, category, unit, default_safety_stock, active, source_updated_at)
            VALUES (?, ?, ?, CAST(? AS item_unit), ?, ?, TIMESTAMPTZ '2000-01-01 00:00:00+00')
            ON CONFLICT (sku) DO NOTHING
            """;

    /** 창고 코드로 창고 id를 찾아 넣는다. 예약량(reserved_stock)은 적재하지 않는다(D-18) */
    private static final String INSERT_STOCK = """
            INSERT INTO stock (warehouse_id, sku, current_qty, safety_stock, location)
            SELECT id, ?, ?, ?, ? FROM warehouse WHERE code = ?
            """;

    /** 현재고가 0보다 큰 재고 행마다 초기 원장 1건 (D-14: ADJUST, 사유 초기 재고, 실행자 SYSTEM) */
    private static final String INSERT_INITIAL_MOVEMENTS = """
            INSERT INTO stock_movement (warehouse_id, sku, delta, qty_after, movement_type, reason,
                                        source_type, actor_employee_no, actor_name, occurred_at)
            SELECT warehouse_id, sku, current_qty, current_qty, 'ADJUST', 'INITIAL_STOCK', 'SEED', 'SYSTEM', '시스템', ?
            FROM stock
            WHERE current_qty > 0
            """;

    private final JdbcTemplate jdbcTemplate;
    private final DemoHistorySeeder demoHistorySeeder;

    @Value("${inventory.seed.warehouses}")
    private Resource warehouseFile;

    @Value("${inventory.seed.items}")
    private Resource itemFile;

    @Value("${inventory.seed.stocks}")
    private Resource stockFile;

    @Value("${inventory.seed.history}")
    private Resource historyFile;

    /** 재고·초기 원장(데모 데이터)까지 넣을지. dev 프로파일에서만 true */
    @Value("${inventory.seed.demo-enabled:false}")
    private boolean demoEnabled;

    /** 재고와 함께 6개월 이동 이력까지 넣을지. demo-enabled가 켜졌을 때만 의미가 있다 */
    @Value("${inventory.seed.history-enabled:false}")
    private boolean historyEnabled;

    @Override
    @Transactional(rollbackFor = Exception.class) // 어떤 예외든 롤백
    public void run(ApplicationArguments args) throws IOException {
        seedWarehouses();
        seedItemSnapshots();
        if (demoEnabled) {
            seedStocksAndInitialMovements();
        }
    }

    private void seedWarehouses() throws IOException {
        List<String[]> rows = readCsv(warehouseFile, WAREHOUSE_HEADER);
        rows.sort(Comparator.comparing((String[] c) -> !"HQ".equals(c[2])));   // HQ 먼저
        List<Object[]> params = rows.stream()
                .map(c -> new Object[] {c[0], c[1], c[2], blankToNull(c[3]), blankToNull(c[4]), Boolean.parseBoolean(c[5])})
                .toList();
        log.info("창고 시드: CSV {}건 중 신규 {}건", params.size(), insertedCount(jdbcTemplate.batchUpdate(INSERT_WAREHOUSE, params)));
    }

    private void seedItemSnapshots() throws IOException {
        List<Object[]> params = readCsv(itemFile, ITEM_HEADER).stream()
                .map(c -> new Object[] {c[0], c[1], c[2], c[3], Integer.parseInt(c[4]), Boolean.parseBoolean(c[6])})
                .toList();
        log.info("부품 사본 시드: CSV {}건 중 신규 {}건", params.size(), insertedCount(jdbcTemplate.batchUpdate(INSERT_SNAPSHOT, params)));
    }

    private void seedStocksAndInitialMovements() throws IOException {
        // 재고부터 본다: 재고가 있으면 원장은 볼 필요가 없다. 둘 다 '있는지'만 확인해서 한 행만 찾으면 끝난다(전체 건수를 세지 않음)
        if (exists("SELECT EXISTS (SELECT 1 FROM stock)")) {
            log.info("재고 시드: 재고가 이미 있어 재고·초기 원장은 건너뜀");
            return;
        }
        if (exists("SELECT EXISTS (SELECT 1 FROM stock_movement)")) {
            // 재고는 비었는데 이동 원장(초기 원장·입고·출고·조정)이 남은 상태: 그 위에 기초 재고를 얹으면 원장 합계가 현재고와 어긋난다
            log.warn("재고 시드: 재고는 비었지만 이동 원장이 남아 있어 적재하지 않음(DB 상태 확인 필요)");
            return;
        }
        List<String[]> rows = readCsv(stockFile, STOCK_HEADER);
        List<Object[]> params = rows.stream()
                .map(c -> new Object[] {c[0], Integer.parseInt(c[2]), Integer.parseInt(c[4]), blankToNull(c[5]), c[1]})
                .toList();
        int stocks = insertedCount(jdbcTemplate.batchUpdate(INSERT_STOCK, params));
        if (stocks != rows.size()) {
            throw new IllegalStateException("재고 시드: CSV " + rows.size() + "행 중 " + stocks + "행만 적재됨(없는 창고 코드 확인)");
        }
        boolean loadHistory = historyEnabled && !hasBusinessRecords();
        if (historyEnabled && !loadHistory) {
            log.warn("이력 시드: 재고 변경·반영 막기·조정·현장 사용 기록이 남아 있어 6개월 이력은 넣지 않음(DB 상태 확인 필요)");
        }
        // 이력을 넣으면 초기 원장은 이력보다 앞선 6/1, 아니면 지금 시각
        OffsetDateTime initialAt = loadHistory ? DemoHistorySeeder.INITIAL_STOCK_AT : OffsetDateTime.now();
        int movements = jdbcTemplate.update(INSERT_INITIAL_MOVEMENTS, initialAt);
        log.info("재고 시드: 재고 {}행, 초기 원장 {}건 적재", stocks, movements);
        if (loadHistory) {
            demoHistorySeeder.seed(historyFile);
        }
    }

    /** 머리글을 확인하고 각 행을 칸 배열로 읽는다(시드 CSV에는 따옴표·쉼표가 든 값이 없다) */
    private List<String[]> readCsv(Resource file, String expectedHeader) throws IOException {
        int columns = expectedHeader.split(",").length;
        List<String[]> rows = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8))) {
            String header = reader.readLine();
            if (header == null || !expectedHeader.equals(header.strip().replace("\uFEFF", ""))) {
                throw new IllegalStateException(file.getFilename() + " 머리글이 예상과 다름: " + header);
            }
            String line;
            int lineNo = 1;
            while ((line = reader.readLine()) != null) {
                lineNo++;
                if (line.isBlank()) {
                    continue;
                }
                String[] c = line.split(",", -1);
                if (c.length != columns) {
                    throw new IllegalStateException(file.getFilename() + " " + lineNo + "행 칸 수가 " + columns + "이 아님: " + line);
                }
                for (int i = 0; i < c.length; i++) {
                    c[i] = c[i].strip();
                }
                rows.add(c);
            }
        }
        return rows;
    }

    /** 이력 시드와 같은 키(주문번호·조정번호·현장 사용 번호)를 쓰는 기록이 이미 있는지. 반영 막기만 남은 경우도 포함 */
    private boolean hasBusinessRecords() {
        return exists("""
                SELECT EXISTS (SELECT 1 FROM stock_change) OR EXISTS (SELECT 1 FROM stock_change_void)
                    OR EXISTS (SELECT 1 FROM stock_adjustment) OR EXISTS (SELECT 1 FROM stock_usage)""");
    }

    private boolean exists(String sql) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(sql, Boolean.class));
    }

    private static int insertedCount(int[] counts) {
        int inserted = 0;
        for (int count : counts) {
            inserted += Math.max(count, 0);
        }
        return inserted;
    }

    private static String blankToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
