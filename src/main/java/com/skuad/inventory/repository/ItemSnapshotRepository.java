package com.skuad.inventory.repository;

import com.skuad.inventory.domain.ItemSnapshot;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ItemSnapshotRepository extends JpaRepository<ItemSnapshot, String> {
}
