package com.skuad.inventory.repository;

import java.util.Optional;

import com.skuad.inventory.domain.Warehouse;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WarehouseRepository extends JpaRepository<Warehouse, Long> {

    Optional<Warehouse> findByCode(String code);

    /**
     * SO 출고용: 수령 지점 행을 공유 잠금(SELECT ... FOR SHARE)으로 읽는다.
     * 출고끼리는 동시에 진행되고, 같은 지점의 비활성화(행 쓰기 잠금)는 출고가 끝날 때까지 기다린다(FR-SO-13).
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select w from Warehouse w where w.code = :code")
    Optional<Warehouse> findByCodeForShare(@Param("code") String code);
}
