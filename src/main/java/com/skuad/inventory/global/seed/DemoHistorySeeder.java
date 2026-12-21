package com.skuad.inventory.global.seed;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 시연용 6개월 이동 이력 적재 (KPI 3 이력 추적·시나리오 4 감사·KPI 2 실사 일치율). InventorySeedRunner가 재고·초기 원장을 넣은 같은 트랜잭션에서 부른다.
 * - CSV 한 줄 = 업무 1건(PO 입고·SO 출고·SO 도착·현장 사용·조정·실사). 실제 API가 남기는 기록(재고 변경·조정·현장 사용 + 이동 원장)을 같은 모양으로 만든다
 * - 시간순으로 재고를 따라가며 변동 후 수량을 계산한다. 음수가 되거나, 자동 발주가 필요했을 현장 사용(처리 후 &lt; 안전재고)이면 전부 롤백
 * - 주문번호는 실제 채번과 겹치지 않게 PO·SO-2026-9001부터(Procurement·Sales에는 없는 시연용 번호). 조정·현장 사용 번호는 채번 표를 같이 올려 다음 실제 번호가 이어진다
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DemoHistorySeeder {

    /** 이력을 넣을 때 초기 재고 원장의 시각. 6개월 이력보다 앞서야 원장이 시간순으로 맞는다 */
    public static final OffsetDateTime INITIAL_STOCK_AT = OffsetDateTime.of(2026, 6, 1, 9, 0, 0, 0, ZoneOffset.ofHours(9));

    private static final String HEADER = "occurred_at,event,warehouse_code,sku,quantity,order_no,destination_code,reason,"
            + "adjust_type,actor_employee_no,actor_name,safety_stock";

    private final JdbcTemplate jdbcTemplate;

    /** 창고·부품 한 행의 현재 상태 */
    private static final class StockRow {
        final long id;
        final long warehouseId;
        int quantity;
        final int appliedSafetyStock;

        StockRow(long id, long warehouseId, int quantity, int appliedSafetyStock) {
            this.id = id;
            this.warehouseId = warehouseId;
            this.quantity = quantity;
            this.appliedSafetyStock = appliedSafetyStock;
        }
    }

    private record Event(int line, OffsetDateTime at, String event, String warehouseCode, String sku, int quantity,
                         String orderNo, String destinationCode, String reason, String adjustType,
                         String actorNo, String actorName, Integer safetyStock) {
    }

    /** @return 만든 이동 원장 건수 */
    public int seed(Resource file) throws IOException {
        Map<String, StockRow> stocks = loadStocks();
        Map<String, Long> warehouseIds = new HashMap<>();
        jdbcTemplate.query("SELECT code, id FROM warehouse", rs -> {
            warehouseIds.put(rs.getString("code"), rs.getLong("id"));
        });
        int movements = 0;
        int usages = 0;
        int adjustments = 0;
        for (Event e : read(file)) {
            StockRow row = stocks.get(key(e.warehouseCode(), e.sku()));
            if (row == null) {
                row = createStock(e, warehouseIds);
                stocks.put(key(e.warehouseCode(), e.sku()), row);
            }
            int before = row.quantity;
            switch (e.event()) {
                case "PO_RECEIVE", "SO_SHIP", "SO_ARRIVE" -> movements += stockChange(e, row, before);
                case "FIELD_USE" -> {
                    usages++;
                    movements += usage(e, row, before, usages);
                }
                case "ADJUST", "STOCKTAKE" -> {
                    adjustments++;
                    movements += adjustment(e, row, before, adjustments);
                }
                default -> throw new IllegalStateException("이력 시드 " + e.line() + "행: 모르는 업무 " + e.event());
            }
        }
        // 다음 실제 조정·현장 사용 번호가 시드 뒤로 이어지게(시드가 마지막 번호를 쓰면 다음 번호부터)
        jdbcTemplate.update("""
                INSERT INTO adjustment_sequence (year, last_no) VALUES (2026, ?)
                ON CONFLICT (year) DO UPDATE SET last_no = GREATEST(adjustment_sequence.last_no, EXCLUDED.last_no)""", adjustments);
        jdbcTemplate.update("""
                INSERT INTO usage_sequence (year, last_no) VALUES (2026, ?)
                ON CONFLICT (year) DO UPDATE SET last_no = GREATEST(usage_sequence.last_no, EXCLUDED.last_no)""", usages);
        log.info("이력 시드: 이동 원장 {}건, 조정·실사 {}건, 현장 사용 {}건 적재", movements, adjustments, usages);
        return movements;
    }

    private Map<String, StockRow> loadStocks() {
        Map<String, StockRow> stocks = new HashMap<>();
        jdbcTemplate.query("""
                SELECT s.id, s.warehouse_id, w.code, s.sku, s.current_qty,
                       COALESCE(s.safety_stock, i.default_safety_stock) AS applied_safety
                FROM stock s JOIN warehouse w ON w.id = s.warehouse_id JOIN item_snapshot i ON i.sku = s.sku""", rs -> {
            stocks.put(key(rs.getString("code"), rs.getString("sku")), new StockRow(rs.getLong("id"),
                    rs.getLong("warehouse_id"), rs.getInt("current_qty"), rs.getInt("applied_safety")));
        });
        return stocks;
    }

    /** 재고 행이 없던 곳(시나리오 4의 강남 릴레이)은 첫 입고 때 만든다. 창고별 안전재고는 CSV 값 */
    private StockRow createStock(Event e, Map<String, Long> warehouseIds) {
        Long warehouseId = warehouseIds.get(e.warehouseCode());
        if (warehouseId == null || e.safetyStock() == null) {
            throw new IllegalStateException("이력 시드 " + e.line() + "행: 재고 행이 없는 곳은 창고와 안전재고가 있어야 함");
        }
        Long id = jdbcTemplate.queryForObject("""
                INSERT INTO stock (warehouse_id, sku, current_qty, safety_stock, created_at, updated_at)
                VALUES (?, ?, 0, ?, ?, ?) RETURNING id""", Long.class, warehouseId, e.sku(), e.safetyStock(), e.at(), e.at());
        return new StockRow(id, warehouseId, 0, e.safetyStock());
    }

    /** PO 입고·SO 출고·SO 도착: 재고 변경 기록 + 라인 + 원장 1건 (IV-API-01이 남기는 모양) */
    private int stockChange(Event e, StockRow row, int before) {
        boolean outbound = e.event().equals("SO_SHIP");
        int after = apply(e, row, before + (outbound ? -e.quantity() : e.quantity()), false);
        Long changeId = jdbcTemplate.queryForObject("""
                INSERT INTO stock_change (change_type, order_no, warehouse_code, destination_code, business_date,
                                          actor_employee_no, actor_name, caller_service, processed_at)
                VALUES (CAST(? AS stock_change_type), ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""", Long.class,
                e.event(), e.orderNo(), e.warehouseCode(), blankToNull(e.destinationCode()), e.at().toLocalDate(),
                e.actorNo(), e.actorName(), e.event().equals("PO_RECEIVE") ? "procurement" : "sales", e.at());
        jdbcTemplate.update("INSERT INTO stock_change_line (stock_change_id, line_no, sku, quantity, quantity_after) VALUES (?, 1, ?, ?, ?)",
                changeId, e.sku(), e.quantity(), after);
        String reason = switch (e.event()) {
            case "PO_RECEIVE" -> "PO_RECEIPT";
            case "SO_SHIP" -> "SO_SHIPMENT";
            default -> "SO_ARRIVAL";
        };
        jdbcTemplate.update("""
                INSERT INTO stock_movement (warehouse_id, sku, delta, qty_after, movement_type, reason, source_type, source_no,
                                            stock_change_id, actor_employee_no, actor_name, occurred_at)
                VALUES (?, ?, ?, ?, CAST(? AS movement_type), CAST(? AS movement_reason), CAST(? AS movement_source), ?, ?, ?, ?, ?)""",
                row.warehouseId, e.sku(), after - before, after, outbound ? "OUTBOUND" : "INBOUND", reason,
                e.orderNo().substring(0, 2), e.orderNo(), changeId, e.actorNo(), e.actorName(), e.at());
        return 1;
    }

    /** 현장 사용: 기록 + 원장 1건 (US-API-01). 처리 후에도 안전재고 이상인 것만 넣어 자동 발주는 필요 없음(NOT_NEEDED) */
    private int usage(Event e, StockRow row, int before, int number) {
        int after = apply(e, row, before - e.quantity(), false);
        if (after < row.appliedSafetyStock) {
            throw new IllegalStateException("이력 시드 " + e.line() + "행: 처리 후 안전재고 미만이라 자동 발주가 필요한 현장 사용");
        }
        String usageNo = "USE-2026-%04d".formatted(number);
        Long usageId = jdbcTemplate.queryForObject("""
                INSERT INTO stock_usage (usage_no, request_id, warehouse_id, sku, quantity, reason, before_qty, after_qty,
                                         safety_stock, actor_employee_no, actor_name, created_at, replenish_status, replenish_updated_at)
                VALUES (?, ?, ?, ?, ?, CAST(? AS usage_reason), ?, ?, ?, ?, ?, ?, 'NOT_NEEDED', ?) RETURNING id""", Long.class,
                usageNo, UUID.nameUUIDFromBytes(usageNo.getBytes(StandardCharsets.UTF_8)), row.warehouseId, e.sku(),
                e.quantity(), e.reason(), before, after, row.appliedSafetyStock, e.actorNo(), e.actorName(), e.at(), e.at());
        jdbcTemplate.update("""
                INSERT INTO stock_movement (warehouse_id, sku, delta, qty_after, movement_type, reason, source_type, source_no,
                                            usage_id, actor_employee_no, actor_name, occurred_at)
                VALUES (?, ?, ?, ?, 'FIELD_USE', CAST(? AS movement_reason), 'USE', ?, ?, ?, ?, ?)""",
                row.warehouseId, e.sku(), after - before, after, e.reason(), usageNo, usageId, e.actorNo(), e.actorName(), e.at());
        return 1;
    }

    /** 조정·실사 (AD-API-01). 실사는 CSV 수량 = 센 수량. 변동이 0이면 조정 기록만 남고 원장은 없다(D-12) */
    private int adjustment(Event e, StockRow row, int before, int number) {
        int target = switch (e.adjustType()) {
            case "INCREASE" -> before + e.quantity();
            case "DECREASE" -> before - e.quantity();
            case "STOCKTAKE" -> e.quantity();
            default -> throw new IllegalStateException("이력 시드 " + e.line() + "행: 모르는 조정 유형 " + e.adjustType());
        };
        int after = apply(e, row, target, true);
        String adjustmentNo = "ADJ-2026-%04d".formatted(number);
        Long adjustmentId = jdbcTemplate.queryForObject("""
                INSERT INTO stock_adjustment (adjustment_no, warehouse_id, sku, adjust_type, requested_qty, before_qty, after_qty,
                                              reason, actor_employee_no, actor_name, created_at)
                VALUES (?, ?, ?, CAST(? AS adjust_type), ?, ?, ?, CAST(? AS adjust_reason), ?, ?, ?) RETURNING id""", Long.class,
                adjustmentNo, row.warehouseId, e.sku(), e.adjustType(), e.quantity(), before, after, e.reason(),
                e.actorNo(), e.actorName(), e.at());
        if (after == before) {
            return 0;
        }
        jdbcTemplate.update("""
                INSERT INTO stock_movement (warehouse_id, sku, delta, qty_after, movement_type, reason, source_type, source_no,
                                            adjustment_id, actor_employee_no, actor_name, occurred_at)
                VALUES (?, ?, ?, ?, 'ADJUST', CAST(? AS movement_reason), 'ADJ', ?, ?, ?, ?, ?)""",
                row.warehouseId, e.sku(), after - before, after, e.reason(), adjustmentNo, adjustmentId,
                e.actorNo(), e.actorName(), e.at());
        return 1;
    }

    /** 재고 행을 새 수량으로 바꾼다. 조정·실사는 최근 조정 일시도 갱신(IV-01 표시) */
    private int apply(Event e, StockRow row, int after, boolean adjusted) {
        if (after < 0) {
            throw new IllegalStateException("이력 시드 " + e.line() + "행: 재고가 음수가 됨");
        }
        jdbcTemplate.update("""
                UPDATE stock SET current_qty = ?, version = version + 1, updated_at = ?,
                                 last_adjusted_at = CASE WHEN ? THEN ? ELSE last_adjusted_at END
                WHERE id = ?""", after, e.at(), adjusted, e.at(), row.id);
        row.quantity = after;
        return after;
    }

    /** 머리글을 확인하고 시간순으로 읽는다(파일이 이미 시간순, 같은 시각은 파일 순서) */
    private List<Event> read(Resource file) throws IOException {
        List<Event> events = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8))) {
            String header = reader.readLine();
            if (header == null || !HEADER.equals(header.strip().replace("\uFEFF", ""))) {
                throw new IllegalStateException(file.getFilename() + " 머리글이 예상과 다름: " + header);
            }
            String line;
            int lineNo = 1;
            OffsetDateTime previous = INITIAL_STOCK_AT;
            while ((line = reader.readLine()) != null) {
                lineNo++;
                if (line.isBlank()) {
                    continue;
                }
                String[] c = line.split(",", -1);
                if (c.length != 12) {
                    throw new IllegalStateException(file.getFilename() + " " + lineNo + "행 칸 수가 12가 아님: " + line);
                }
                OffsetDateTime at = OffsetDateTime.parse(c[0].strip());
                if (!at.isAfter(INITIAL_STOCK_AT) || at.isBefore(previous)) {
                    throw new IllegalStateException(file.getFilename() + " " + lineNo + "행: 초기 재고 뒤의 시간순이어야 함");
                }
                previous = at;
                events.add(new Event(lineNo, at, c[1].strip(), c[2].strip(), c[3].strip(), Integer.parseInt(c[4].strip()),
                        c[5].strip(), c[6].strip(), c[7].strip(), c[8].strip(), c[9].strip(), c[10].strip(),
                        c[11].isBlank() ? null : Integer.valueOf(c[11].strip())));
            }
        }
        return events;
    }

    private static String key(String warehouseCode, String sku) {
        return warehouseCode + "|" + sku;
    }

    private static String blankToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
