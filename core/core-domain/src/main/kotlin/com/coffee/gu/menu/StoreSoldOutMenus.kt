package com.coffee.gu.menu

data class StoreSoldOutMenus(
    val soldOutMenuIds: Set<Long> = emptySet(),
) {
    fun isSoldOut(menu: Menu): Boolean = menu.id in soldOutMenuIds

    companion object {
        val EMPTY = StoreSoldOutMenus()
    }
}
