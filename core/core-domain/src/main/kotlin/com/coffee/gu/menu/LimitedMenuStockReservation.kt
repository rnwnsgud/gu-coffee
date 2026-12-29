package com.coffee.gu.menu

import com.coffee.gu.enums.LimitedMenuReservationStatus
import java.time.LocalDate
import java.time.LocalDateTime

class LimitedMenuStockReservation(
    val id: Long = 0L,
    val orderKey: String,
    val menuId: Long,
    val principalKey: String,
    val quantity: Int,
    val unitSeqs: List<Int>,
    val status: LimitedMenuReservationStatus,
    val purchaseDate: LocalDate,
    val expiresAt: LocalDateTime,
    val confirmedAt: LocalDateTime? = null,
    val releasedAt: LocalDateTime? = null,
) {
    val isReserved: Boolean
        get() = status == LimitedMenuReservationStatus.RESERVED

    val isConfirming: Boolean
        get() = status == LimitedMenuReservationStatus.CONFIRMING

    val isConfirmed: Boolean
        get() = status == LimitedMenuReservationStatus.CONFIRMED

    val isReleasable: Boolean
        get() = status == LimitedMenuReservationStatus.RESERVED ||
            status == LimitedMenuReservationStatus.CONFIRMING ||
            status == LimitedMenuReservationStatus.CONFIRMED

    fun isExpiredAt(now: LocalDateTime): Boolean {
        return isReserved && !expiresAt.isAfter(now)
    }

    fun markConfirming(): LimitedMenuStockReservation {
        return copy(status = LimitedMenuReservationStatus.CONFIRMING)
    }

    fun markConfirmed(now: LocalDateTime): LimitedMenuStockReservation {
        return copy(
            status = LimitedMenuReservationStatus.CONFIRMED,
            confirmedAt = now,
        )
    }

    fun markReleased(now: LocalDateTime): LimitedMenuStockReservation {
        return copy(
            status = LimitedMenuReservationStatus.RELEASED,
            releasedAt = now,
        )
    }

    fun markExpired(now: LocalDateTime): LimitedMenuStockReservation {
        return copy(
            status = LimitedMenuReservationStatus.EXPIRED,
            releasedAt = now,
        )
    }

    private fun copy(
        status: LimitedMenuReservationStatus = this.status,
        confirmedAt: LocalDateTime? = this.confirmedAt,
        releasedAt: LocalDateTime? = this.releasedAt,
    ): LimitedMenuStockReservation {
        return LimitedMenuStockReservation(
            id = id,
            orderKey = orderKey,
            menuId = menuId,
            principalKey = principalKey,
            quantity = quantity,
            unitSeqs = unitSeqs,
            status = status,
            purchaseDate = purchaseDate,
            expiresAt = expiresAt,
            confirmedAt = confirmedAt,
            releasedAt = releasedAt,
        )
    }
}
