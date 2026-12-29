package com.coffee.gu.menu

import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class LimitedMenuReservationExpiryScheduler(
    private val limitedMenuStockManager: LimitedMenuStockManager,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(fixedDelayString = "\${limited-menu.expiry-reclaim-delay-millis:5000}")
    fun reclaimExpiredReservations() {
        val reclaimedCount = limitedMenuStockManager.reclaimExpiredBatch()
        if (reclaimedCount > 0) {
            log.info("한정 메뉴 만료 예약 회수 완료: reclaimedCount={}", reclaimedCount)
        }
    }
}
