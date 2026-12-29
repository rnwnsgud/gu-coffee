package com.coffee.gu.menu

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.IdClass
import jakarta.persistence.Table
import java.io.Serializable

data class LimitedMenuStockUnitId(
    val menuId: Long = 0L,
    val unitSeq: Int = 0,
) : Serializable

@Entity
@Table(name = "limited_menu_stock_unit")
@IdClass(LimitedMenuStockUnitId::class)
class LimitedMenuStockUnitEntity(
    @Id
    @Column(name = "menu_id", nullable = false)
    val menuId: Long = 0L,
    @Id
    @Column(name = "unit_seq", nullable = false)
    val unitSeq: Int = 0,
)
