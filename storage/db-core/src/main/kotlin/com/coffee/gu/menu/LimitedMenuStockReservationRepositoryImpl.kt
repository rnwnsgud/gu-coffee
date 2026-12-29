package com.coffee.gu.menu

import com.coffee.gu.enums.LimitedMenuReservationStatus
import com.coffee.gu.menu.QLimitedMenuReservationEntity.limitedMenuReservationEntity
import com.querydsl.jpa.impl.JPAQueryFactory
import jakarta.persistence.EntityManager
import jakarta.persistence.LockModeType
import org.hibernate.jpa.AvailableHints
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.LocalDateTime

@Repository
class LimitedMenuStockReservationRepositoryImpl(
    private val entityManager: EntityManager,
    private val queryFactory: JPAQueryFactory,
    private val stockUnitJpaRepository: LimitedMenuStockUnitJpaRepository,
    private val reservationJpaRepository: LimitedMenuReservationJpaRepository,
) : LimitedMenuStockReservationRepository {

    override fun claimStockUnits(menuId: Long, quantity: Int): List<Int> {
        if (quantity <= 0) return emptyList()
        @Suppress("UNCHECKED_CAST")
        val claimedSeqs = entityManager.createNativeQuery(
            """
            SELECT unit_seq
            FROM limited_menu_stock_unit
            WHERE menu_id = :menuId
            ORDER BY unit_seq ASC
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """.trimIndent(),
        )
            .setParameter("menuId", menuId)
            .setParameter("limit", quantity)
            .resultList
            .map { (it as Number).toInt() }

        if (claimedSeqs.isEmpty()) return emptyList()

        entityManager.createNativeQuery(
            """
            DELETE FROM limited_menu_stock_unit
            WHERE menu_id = :menuId AND unit_seq IN (:unitSeqs)
            """.trimIndent(),
        )
            .setParameter("menuId", menuId)
            .setParameter("unitSeqs", claimedSeqs)
            .executeUpdate()

        return claimedSeqs
    }

    override fun restoreStockUnits(menuId: Long, unitSeqs: List<Int>) {
        if (unitSeqs.isEmpty()) return
        for (unitSeq in unitSeqs) {
            entityManager.createNativeQuery(
                """
                INSERT IGNORE INTO limited_menu_stock_unit (menu_id, unit_seq)
                VALUES (:menuId, :unitSeq)
                """.trimIndent(),
            )
                .setParameter("menuId", menuId)
                .setParameter("unitSeq", unitSeq)
                .executeUpdate()
        }
    }

    override fun countAvailableStockUnits(menuId: Long): Int {
        return stockUnitJpaRepository.countByMenuId(menuId).toInt()
    }

    override fun tryClaimDailyPurchase(
        menuId: Long,
        principalKey: String,
        purchaseDate: LocalDate,
        orderKey: String,
    ): Boolean {
        val inserted = entityManager.createNativeQuery(
            """
            INSERT IGNORE INTO limited_menu_daily_purchase (menu_id, principal_key, purchase_date, order_key)
            VALUES (:menuId, :principalKey, :purchaseDate, :orderKey)
            """.trimIndent(),
        )
            .setParameter("menuId", menuId)
            .setParameter("principalKey", principalKey)
            .setParameter("purchaseDate", purchaseDate)
            .setParameter("orderKey", orderKey)
            .executeUpdate()
        return inserted > 0
    }

    override fun releaseDailyPurchase(
        menuId: Long,
        principalKey: String,
        purchaseDate: LocalDate,
        orderKey: String,
    ) {
        entityManager.createNativeQuery(
            """
            DELETE FROM limited_menu_daily_purchase
            WHERE menu_id = :menuId
              AND principal_key = :principalKey
              AND purchase_date = :purchaseDate
              AND order_key = :orderKey
            """.trimIndent(),
        )
            .setParameter("menuId", menuId)
            .setParameter("principalKey", principalKey)
            .setParameter("purchaseDate", purchaseDate)
            .setParameter("orderKey", orderKey)
            .executeUpdate()
    }

    override fun saveReservation(reservation: LimitedMenuStockReservation): LimitedMenuStockReservation {
        val target = if (reservation.id != 0L) {
            reservationJpaRepository.findByIdOrNull(reservation.id)?.apply {
                status = reservation.status
                confirmedAt = reservation.confirmedAt
                releasedAt = reservation.releasedAt
            } ?: LimitedMenuReservationEntity.from(reservation)
        } else {
            LimitedMenuReservationEntity.from(reservation)
        }
        return reservationJpaRepository.saveAndFlush(target).toModel()
    }

    override fun findByOrderKeyAndMenuId(orderKey: String, menuId: Long): LimitedMenuStockReservation? {
        return reservationJpaRepository.findByOrderKeyAndMenuId(orderKey, menuId)?.toModel()
    }

    override fun findByOrderKeyAndMenuIdWithLock(orderKey: String, menuId: Long): LimitedMenuStockReservation? {
        return reservationJpaRepository.findByOrderKeyAndMenuIdForUpdate(orderKey, menuId)?.toModel()
    }

    override fun findExpiredReservationsByMenuIdWithSkipLocked(
        menuId: Long,
        now: LocalDateTime,
        limit: Int,
    ): List<LimitedMenuStockReservation> {
        return queryFactory.selectFrom(limitedMenuReservationEntity)
            .where(
                limitedMenuReservationEntity.menuId.eq(menuId),
                limitedMenuReservationEntity.status.eq(LimitedMenuReservationStatus.RESERVED),
                limitedMenuReservationEntity.expiresAt.loe(now),
            )
            .orderBy(limitedMenuReservationEntity.expiresAt.asc(), limitedMenuReservationEntity.id.asc())
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .setHint(AvailableHints.HINT_SPEC_LOCK_TIMEOUT, -2)
            .limit(limit.toLong())
            .fetch()
            .map { it.toModel() }
    }

    override fun findExpiredReservationsByMenuIdAndPrincipalWithSkipLocked(
        menuId: Long,
        principalKey: String,
        purchaseDate: LocalDate,
        now: LocalDateTime,
    ): List<LimitedMenuStockReservation> {
        return queryFactory.selectFrom(limitedMenuReservationEntity)
            .where(
                limitedMenuReservationEntity.menuId.eq(menuId),
                limitedMenuReservationEntity.principalKey.eq(principalKey),
                limitedMenuReservationEntity.purchaseDate.eq(purchaseDate),
                limitedMenuReservationEntity.status.eq(LimitedMenuReservationStatus.RESERVED),
                limitedMenuReservationEntity.expiresAt.loe(now),
            )
            .orderBy(limitedMenuReservationEntity.id.asc())
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .setHint(AvailableHints.HINT_SPEC_LOCK_TIMEOUT, -2)
            .fetch()
            .map { it.toModel() }
    }

    override fun findExpiredReservationsWithSkipLocked(
        now: LocalDateTime,
        limit: Int,
    ): List<LimitedMenuStockReservation> {
        return queryFactory.selectFrom(limitedMenuReservationEntity)
            .where(
                limitedMenuReservationEntity.status.eq(LimitedMenuReservationStatus.RESERVED),
                limitedMenuReservationEntity.expiresAt.loe(now),
            )
            .orderBy(limitedMenuReservationEntity.expiresAt.asc(), limitedMenuReservationEntity.id.asc())
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .setHint(AvailableHints.HINT_SPEC_LOCK_TIMEOUT, -2)
            .limit(limit.toLong())
            .fetch()
            .map { it.toModel() }
    }

    override fun sumExpiredReservedQuantityByMenuId(menuId: Long, now: LocalDateTime): Int {
        return reservationJpaRepository.sumExpiredQuantityByMenuId(
            menuId = menuId,
            status = LimitedMenuReservationStatus.RESERVED,
            now = now,
        )
    }
}
