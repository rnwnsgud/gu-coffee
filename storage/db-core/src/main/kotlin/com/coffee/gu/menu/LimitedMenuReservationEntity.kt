package com.coffee.gu.menu

import com.coffee.gu.BaseEntity
import com.coffee.gu.enums.LimitedMenuReservationStatus
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.time.LocalDate
import java.time.LocalDateTime

@Entity
@Table(
    name = "limited_menu_reservation",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_limited_menu_reservation_order_menu",
            columnNames = ["order_key", "menu_id"],
        ),
    ],
    indexes = [
        Index(name = "idx_lmr_menu_status_expires", columnList = "menu_id, status, expires_at"),
        Index(name = "idx_lmr_status_expires", columnList = "status, expires_at"),
        Index(
            name = "idx_lmr_menu_principal_date_status",
            columnList = "menu_id, principal_key, purchase_date, status",
        ),
    ],
)
class LimitedMenuReservationEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long = 0L,
    @Column(name = "order_key", nullable = false, length = 100)
    val orderKey: String,
    @Column(name = "menu_id", nullable = false)
    val menuId: Long,
    @Column(name = "principal_key", nullable = false, length = 100)
    val principalKey: String,
    @Column(name = "quantity", nullable = false)
    val quantity: Int,
    @Column(name = "unit_seqs", nullable = false, columnDefinition = "TEXT")
    val unitSeqs: String,
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    var status: LimitedMenuReservationStatus,
    @Column(name = "purchase_date", nullable = false)
    val purchaseDate: LocalDate,
    @Column(name = "expires_at", nullable = false)
    val expiresAt: LocalDateTime,
    @Column(name = "confirmed_at")
    var confirmedAt: LocalDateTime? = null,
    @Column(name = "released_at")
    var releasedAt: LocalDateTime? = null,
) : BaseEntity() {

    fun toModel(): LimitedMenuStockReservation {
        val parsedUnitSeqs = unitSeqs.split(",")
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { it.toInt() }
            .toList()
        return LimitedMenuStockReservation(
            id = id,
            orderKey = orderKey,
            menuId = menuId,
            principalKey = principalKey,
            quantity = quantity,
            unitSeqs = parsedUnitSeqs,
            status = status,
            purchaseDate = purchaseDate,
            expiresAt = expiresAt,
            confirmedAt = confirmedAt,
            releasedAt = releasedAt,
        )
    }

    companion object {
        fun from(reservation: LimitedMenuStockReservation): LimitedMenuReservationEntity {
            return LimitedMenuReservationEntity(
                id = reservation.id,
                orderKey = reservation.orderKey,
                menuId = reservation.menuId,
                principalKey = reservation.principalKey,
                quantity = reservation.quantity,
                unitSeqs = reservation.unitSeqs.joinToString(","),
                status = reservation.status,
                purchaseDate = reservation.purchaseDate,
                expiresAt = reservation.expiresAt,
                confirmedAt = reservation.confirmedAt,
                releasedAt = reservation.releasedAt,
            )
        }
    }
}
