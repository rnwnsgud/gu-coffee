package com.coffee.gu.menu

import java.time.LocalDate
import java.time.LocalDateTime

interface LimitedMenuStockReservationRepository {

    fun claimStockUnits(menuId: Long, quantity: Int): List<Int>

    fun restoreStockUnits(menuId: Long, unitSeqs: List<Int>)

    fun countAvailableStockUnits(menuId: Long): Int

    fun tryClaimDailyPurchase(
        menuId: Long,
        principalKey: String,
        purchaseDate: LocalDate,
        orderKey: String,
    ): Boolean

    fun releaseDailyPurchase(
        menuId: Long,
        principalKey: String,
        purchaseDate: LocalDate,
        orderKey: String,
    )

    fun saveReservation(reservation: LimitedMenuStockReservation): LimitedMenuStockReservation

    fun findByOrderKeyAndMenuId(orderKey: String, menuId: Long): LimitedMenuStockReservation?

    fun findByOrderKeyAndMenuIdWithLock(orderKey: String, menuId: Long): LimitedMenuStockReservation?

    fun findExpiredReservationsByMenuIdWithSkipLocked(
        menuId: Long,
        now: LocalDateTime,
        limit: Int,
    ): List<LimitedMenuStockReservation>

    fun findExpiredReservationsByMenuIdAndPrincipalWithSkipLocked(
        menuId: Long,
        principalKey: String,
        purchaseDate: LocalDate,
        now: LocalDateTime,
    ): List<LimitedMenuStockReservation>

    fun findExpiredReservationsWithSkipLocked(
        now: LocalDateTime,
        limit: Int,
    ): List<LimitedMenuStockReservation>

    fun sumExpiredReservedQuantityByMenuId(menuId: Long, now: LocalDateTime): Int
}
