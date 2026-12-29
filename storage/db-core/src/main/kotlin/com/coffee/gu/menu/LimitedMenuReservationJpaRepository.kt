package com.coffee.gu.menu

import com.coffee.gu.enums.LimitedMenuReservationStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDateTime

interface LimitedMenuReservationJpaRepository : JpaRepository<LimitedMenuReservationEntity, Long> {
    fun findByOrderKeyAndMenuId(orderKey: String, menuId: Long): LimitedMenuReservationEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM LimitedMenuReservationEntity r WHERE r.orderKey = :orderKey AND r.menuId = :menuId")
    fun findByOrderKeyAndMenuIdForUpdate(
        @Param("orderKey") orderKey: String,
        @Param("menuId") menuId: Long,
    ): LimitedMenuReservationEntity?

    @Query(
        """
        SELECT COALESCE(SUM(r.quantity), 0)
        FROM LimitedMenuReservationEntity r
        WHERE r.menuId = :menuId AND r.status = :status
        """,
    )
    fun sumQuantityByMenuIdAndStatus(
        @Param("menuId") menuId: Long,
        @Param("status") status: LimitedMenuReservationStatus,
    ): Int

    @Query(
        """
        SELECT COALESCE(SUM(r.quantity), 0)
        FROM LimitedMenuReservationEntity r
        WHERE r.menuId = :menuId
          AND r.status = :status
          AND r.expiresAt <= :now
        """,
    )
    fun sumExpiredQuantityByMenuId(
        @Param("menuId") menuId: Long,
        @Param("status") status: LimitedMenuReservationStatus,
        @Param("now") now: LocalDateTime,
    ): Int
}
