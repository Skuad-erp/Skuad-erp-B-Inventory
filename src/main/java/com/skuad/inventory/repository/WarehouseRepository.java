package com.skuad.inventory.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.skuad.inventory.domain.Warehouse;
import com.skuad.inventory.domain.WarehouseType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WarehouseRepository extends JpaRepository<Warehouse, Long>, JpaSpecificationExecutor<Warehouse> {

    Optional<Warehouse> findByCode(String code);

    boolean existsByCode(String code);

    /** WH-API-05: 창고 행을 쓰기 잠금(SELECT ... FOR UPDATE). 같은 지점으로 가는 SO 출고(FOR SHARE)와 겹치지 않게 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from Warehouse w where w.code = :code")
    Optional<Warehouse> findByCodeForUpdate(@Param("code") String code);

    /** WH-API-05: 활성 창고 수(유형별). 마지막 활성 본사 창고 확인용 */
    long countByTypeAndActiveTrue(WarehouseType type);

    /** WH-API-05: 이 본사 창고를 담당 창고로 쓰는 활성 지점이 있나(D-23) */
    boolean existsBySupplyWarehouseCodeAndActiveTrue(String supplyWarehouseCode);

    /** 목록의 담당 창고 이름을 한 번에 가져오기(행마다 조회하지 않게) */
    List<Warehouse> findByCodeIn(Collection<String> codes);

    /** WH-API-06: 활성 창고 전체, 본사 창고 먼저(type HQ < BRANCH), 코드 오름차순 */
    List<Warehouse> findByActiveTrueOrderByTypeAscCodeAsc();

    /** TN-API-01: 지점 창고 전체(비활성 포함), 코드 오름차순 */
    List<Warehouse> findByTypeOrderByCodeAsc(WarehouseType type);

    /** TN-API-01: 활성 지점 창고만, 코드 오름차순 */
    List<Warehouse> findByTypeAndActiveTrueOrderByCodeAsc(WarehouseType type);

    /**
     * 창고 행을 공유 잠금(SELECT ... FOR SHARE)으로 읽는다. 재고 변경의 대상 창고·수령 지점, 지점 등록·수정의 담당 본사 창고.
     * 공유 잠금끼리는 동시에 진행되고, 같은 창고의 비활성화(행 쓰기 잠금)와는 한쪽이 끝날 때까지 기다린다(FR-SO-13, ERD 5.1·5.3).
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select w from Warehouse w where w.code = :code")
    Optional<Warehouse> findByCodeForShare(@Param("code") String code);

    /**
     * IV-API-07: 이름에 패턴이 들어가는 창고 코드(활성·비활성 모두). 영문 대소문자는 구분하지 않는다.
     * 패턴의 %·_는 서비스에서 \로 이스케이프해서 넘긴다(글자 그대로 검색).
     */
    @Query("""
            select w.code from Warehouse w
            where w.type = :type and lower(w.name) like lower(:pattern) escape '\\'
            order by w.code""")
    List<String> findCodesByTypeAndNameLike(@Param("type") WarehouseType type, @Param("pattern") String pattern);
}
