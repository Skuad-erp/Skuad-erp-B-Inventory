package com.skuad.inventory.repository;

import java.time.OffsetDateTime;

import com.skuad.inventory.domain.ItemUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 부품 사본 쓰기(FR-IF-07, IV-API-06·기동 맞춤·원본 조회 보충). 원본 수정 시각이 지금 사본보다 **더 최신일 때만** 바꾼다(DEC-113).
 * 같은 시각이면 바꾸지 않는다 → 같은 요청을 여러 번 받아도, 순서가 뒤바뀌어 도착해도 최종 사본은 가장 최신 원본과 같다.
 * 비교·쓰기를 INSERT ... ON CONFLICT 한 문장으로 해서 동시에 두 요청이 와도 오래된 쪽이 이기지 않는다
 */
@Repository
@RequiredArgsConstructor
public class ItemSnapshotWriter {

    private final NamedParameterJdbcTemplate jdbcTemplate;

    /** @return 사본을 새로 만들었거나 바꿨으면 true, 지금 사본이 같거나 더 최신이라 그대로 두면 false */
    public boolean upsertIfNewer(String sku, String name, String category, ItemUnit unit, int defaultSafetyStock,
                                 boolean active, OffsetDateTime sourceUpdatedAt) {
        int changed = jdbcTemplate.update("""
                INSERT INTO item_snapshot (sku, name, category, unit, default_safety_stock, active, source_updated_at, synced_at)
                VALUES (:sku, :name, :category, CAST(:unit AS item_unit), :defaultSafetyStock, :active, :sourceUpdatedAt, now())
                ON CONFLICT (sku) DO UPDATE SET
                    name = EXCLUDED.name, category = EXCLUDED.category, unit = EXCLUDED.unit,
                    default_safety_stock = EXCLUDED.default_safety_stock, active = EXCLUDED.active,
                    source_updated_at = EXCLUDED.source_updated_at, synced_at = now()
                WHERE item_snapshot.source_updated_at < EXCLUDED.source_updated_at""",
                new MapSqlParameterSource()
                        .addValue("sku", sku).addValue("name", name).addValue("category", category)
                        .addValue("unit", unit.name()).addValue("defaultSafetyStock", defaultSafetyStock)
                        .addValue("active", active).addValue("sourceUpdatedAt", sourceUpdatedAt));
        return changed > 0;
    }
}
