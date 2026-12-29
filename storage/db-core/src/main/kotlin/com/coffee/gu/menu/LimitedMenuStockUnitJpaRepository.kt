package com.coffee.gu.menu

import org.springframework.data.jpa.repository.JpaRepository

interface LimitedMenuStockUnitJpaRepository : JpaRepository<LimitedMenuStockUnitEntity, LimitedMenuStockUnitId> {
    fun countByMenuId(menuId: Long): Long
}
