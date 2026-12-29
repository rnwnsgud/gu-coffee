package com.coffee.gu.menu

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.IdClass
import jakarta.persistence.Table
import java.io.Serializable
import java.time.LocalDate

data class LimitedMenuDailyPurchaseId(
    val menuId: Long = 0L,
    val principalKey: String = "",
    val purchaseDate: LocalDate = LocalDate.EPOCH,
) : Serializable

@Entity
@Table(name = "limited_menu_daily_purchase")
@IdClass(LimitedMenuDailyPurchaseId::class)
class LimitedMenuDailyPurchaseEntity(
    @Id
    @Column(name = "menu_id", nullable = false)
    val menuId: Long = 0L,
    @Id
    @Column(name = "principal_key", nullable = false, length = 100)
    val principalKey: String = "",
    @Id
    @Column(name = "purchase_date", nullable = false)
    val purchaseDate: LocalDate = LocalDate.EPOCH,
    @Column(name = "order_key", nullable = false, length = 100)
    val orderKey: String = "",
)
