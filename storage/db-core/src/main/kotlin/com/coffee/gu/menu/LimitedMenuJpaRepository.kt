package com.coffee.gu.menu

import org.springframework.data.jpa.repository.JpaRepository

interface LimitedMenuJpaRepository : JpaRepository<LimitedMenuEntity, Long> {
    fun findByMenuId(menuId: Long): LimitedMenuEntity?
}
