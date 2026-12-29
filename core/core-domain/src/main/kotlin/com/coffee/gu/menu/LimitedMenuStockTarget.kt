package com.coffee.gu.menu

data class LimitedMenuStockTarget(
    val orderKey: String,
    val menuQuantities: Map<Long, Int>,
)
