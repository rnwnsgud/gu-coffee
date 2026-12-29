package com.coffee.gu.menu

import org.springframework.stereotype.Service
import java.time.LocalDateTime
import java.time.ZoneId

@Service
class LimitedMenuService(
    private val limitedMenuFinder: LimitedMenuFinder,
    private val limitedMenuStockManager: LimitedMenuStockManager,
) {
    fun getByMenuId(menuId: Long): LimitedMenu {
        return limitedMenuFinder.getByMenuId(menuId)
    }

    fun getAvailableStock(
        menuId: Long,
        now: LocalDateTime = LocalDateTime.now(ZoneId.of("Asia/Seoul")),
    ): Int {
        return limitedMenuStockManager.getAvailableStock(menuId, now)
    }
}
