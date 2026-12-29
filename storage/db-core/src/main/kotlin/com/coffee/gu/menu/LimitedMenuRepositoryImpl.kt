package com.coffee.gu.menu

import com.coffee.gu.enums.LimitedMenuReservationStatus
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class LimitedMenuRepositoryImpl(
    private val limitedMenuJpaRepository: LimitedMenuJpaRepository,
    private val limitedMenuReservationJpaRepository: LimitedMenuReservationJpaRepository,
    private val menuJpaRepository: MenuJpaRepository,
) : LimitedMenuRepository {

    override fun findByMenuId(menuId: Long): LimitedMenu? {
        val limitedMenu = limitedMenuJpaRepository.findByMenuId(menuId) ?: return null
        val menu = menuJpaRepository.findByIdOrNull(limitedMenu.menuId)?.toModel() ?: return null
        val soldQuantity = limitedMenuReservationJpaRepository.sumQuantityByMenuIdAndStatus(
            menuId = menuId,
            status = LimitedMenuReservationStatus.CONFIRMED,
        )
        return limitedMenu.toModel(menu, soldQuantity)
    }

    override fun findAllPolicies(): List<LimitedMenuPolicy> {
        return limitedMenuJpaRepository.findAll().map { it.toPolicy() }
    }
}
