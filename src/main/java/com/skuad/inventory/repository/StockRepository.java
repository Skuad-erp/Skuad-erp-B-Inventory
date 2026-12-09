package com.skuad.inventory.repository;

import java.util.Collection;
import java.util.List;

import com.skuad.inventory.domain.Stock;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StockRepository extends JpaRepository<Stock, Long> {

    List<Stock> findByWarehouseIdAndSkuIn(Long warehouseId, Collection<String> skus);
}
