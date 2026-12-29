package com.coffee.gu.menu

class LimitedMenu(
    val id: Long = 0,
    val menu: Menu,
    val totalQuantity: Int,
    val soldQuantity: Int = 0,
    val maxPurchasePerUser: Int = 1,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LimitedMenu) return false
        return id != 0L && id == other.id
    }

    override fun hashCode(): Int {
        return id.hashCode()
    }
}
