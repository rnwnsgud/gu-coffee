package com.coffee.gu.menu

import com.coffee.gu.CoreException
import com.coffee.gu.ErrorType
import com.coffee.gu.enums.LimitedMenuReservationStatus
import com.coffee.gu.enums.LimitedMenuStockConfirmationResult
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime
import java.time.ZoneId

@Component
class LimitedMenuStockManager(
    private val limitedMenuFinder: LimitedMenuFinder,
    private val stockReservationRepository: LimitedMenuStockReservationRepository,
    @param:Value("\${limited-menu.reservation-ttl-millis:180000}")
    private val defaultReservationTtlMillis: Long = DEFAULT_RESERVATION_TTL_MILLIS,
) {
    fun getAvailableStock(
        menuId: Long,
        now: LocalDateTime = LocalDateTime.now(SEOUL_ZONE_ID),
    ): Int {
        val availableUnits = stockReservationRepository.countAvailableStockUnits(menuId)
        val reclaimableExpired = stockReservationRepository.sumExpiredReservedQuantityByMenuId(menuId, now)
        return (availableUnits + reclaimableExpired).coerceAtLeast(0)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun reserveIfLimited(
        orderKey: String,
        principalKey: String,
        menuQuantities: Map<Long, Int>,
        ttlMillis: Long? = null,
        now: LocalDateTime = LocalDateTime.now(SEOUL_ZONE_ID),
    ) {
        val policies = findLimitedMenuPoliciesInOrder(menuQuantities)
        if (policies.isEmpty()) return

        policies.forEach { policy ->
            val requestQuantity = menuQuantities[policy.menuId] ?: return@forEach
            policy.validateOrderQuantity(requestQuantity)
        }

        val effectiveTtlMillis = ttlMillis ?: defaultReservationTtlMillis
        val purchaseDate = now.toLocalDate()
        val expiresAt = now.plusNanos(effectiveTtlMillis * 1_000_000L)

        for (policy in policies) {
            val requestQuantity = menuQuantities[policy.menuId] ?: continue
            val existing = stockReservationRepository.findByOrderKeyAndMenuId(orderKey, policy.menuId)
            if (existing != null && existing.isReserved) {
                continue
            }

            // 잠금 순서 통일: [1. stock_unit SKIP LOCKED 점유/삭제 -> 2. daily_purchase 선점 -> 3. reservation 기록]
            val claimedUnits = claimUnitsWithLazyReclaim(policy.menuId, requestQuantity, now)

            var dailyClaimed = stockReservationRepository.tryClaimDailyPurchase(
                menuId = policy.menuId,
                principalKey = principalKey,
                purchaseDate = purchaseDate,
                orderKey = orderKey,
            )
            if (!dailyClaimed) {
                val reclaimedOwn = reclaimExpiredForPrincipal(policy.menuId, principalKey, purchaseDate, now)
                if (reclaimedOwn > 0) {
                    dailyClaimed = stockReservationRepository.tryClaimDailyPurchase(
                        menuId = policy.menuId,
                        principalKey = principalKey,
                        purchaseDate = purchaseDate,
                        orderKey = orderKey,
                    )
                }
            }
            if (!dailyClaimed) {
                throw CoreException(ErrorType.LIMITED_MENU_ALREADY_PURCHASED)
            }

            stockReservationRepository.saveReservation(
                LimitedMenuStockReservation(
                    orderKey = orderKey,
                    menuId = policy.menuId,
                    principalKey = principalKey,
                    quantity = requestQuantity,
                    unitSeqs = claimedUnits,
                    status = LimitedMenuReservationStatus.RESERVED,
                    purchaseDate = purchaseDate,
                    expiresAt = expiresAt,
                ),
            )
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun beginConfirmationIfLimited(
        target: LimitedMenuStockTarget,
        now: LocalDateTime = LocalDateTime.now(SEOUL_ZONE_ID),
    ): LimitedMenuStockConfirmationResult {
        val menuQuantities = target.menuQuantities
        val policies = findLimitedMenuPoliciesInOrder(menuQuantities)
        if (policies.isEmpty()) return LimitedMenuStockConfirmationResult.CONFIRMED

        policies.forEach { policy ->
            val requestQuantity = menuQuantities[policy.menuId] ?: return@forEach
            policy.validateOrderQuantity(requestQuantity)
        }

        val lockedReservations = mutableListOf<LimitedMenuStockReservation>()
        var expired = false

        for (policy in policies) {
            if (menuQuantities[policy.menuId] == null) continue
            val reservation = stockReservationRepository.findByOrderKeyAndMenuIdWithLock(target.orderKey, policy.menuId)
            if (reservation == null) {
                expired = true
                continue
            }
            if (reservation.isExpiredAt(now)) {
                expireReservation(reservation, now)
                expired = true
                continue
            }
            if (reservation.isReserved) {
                val confirming = stockReservationRepository.saveReservation(reservation.markConfirming())
                lockedReservations.add(confirming)
            } else if (reservation.isConfirming) {
                lockedReservations.add(reservation)
            } else {
                expired = true
            }
        }

        if (expired) {
            for (reservation in lockedReservations) {
                releaseReservation(reservation, now)
            }
            return LimitedMenuStockConfirmationResult.EXPIRED
        }
        return LimitedMenuStockConfirmationResult.CONFIRMED
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun confirmReservationIfLimited(
        target: LimitedMenuStockTarget,
        now: LocalDateTime = LocalDateTime.now(SEOUL_ZONE_ID),
    ) {
        val limitedMenuIds = findLimitedMenuIdsInOrder(target.menuQuantities)
        if (limitedMenuIds.isEmpty()) return

        for (menuId in limitedMenuIds) {
            val reservation = stockReservationRepository.findByOrderKeyAndMenuIdWithLock(target.orderKey, menuId)
                ?: throw CoreException(ErrorType.LIMITED_MENU_SOLD_OUT)
            if (reservation.isConfirmed) {
                continue
            }
            if (reservation.isExpiredAt(now) || (!reservation.isConfirming && !reservation.isReserved)) {
                throw CoreException(ErrorType.LIMITED_MENU_SOLD_OUT)
            }
            stockReservationRepository.saveReservation(reservation.markConfirmed(now))
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun releaseIfLimited(
        target: LimitedMenuStockTarget,
        now: LocalDateTime = LocalDateTime.now(SEOUL_ZONE_ID),
    ) {
        val limitedMenuIds = findLimitedMenuIdsInOrder(target.menuQuantities)
        if (limitedMenuIds.isEmpty()) return

        for (menuId in limitedMenuIds) {
            val reservation = stockReservationRepository.findByOrderKeyAndMenuIdWithLock(target.orderKey, menuId)
                ?: continue
            if (reservation.isReleasable) {
                releaseReservation(reservation, now)
            }
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun reclaimExpiredBatch(
        now: LocalDateTime = LocalDateTime.now(SEOUL_ZONE_ID),
        limit: Int = DEFAULT_RECLAIM_BATCH_SIZE,
    ): Int {
        val expiredReservations = stockReservationRepository.findExpiredReservationsWithSkipLocked(now, limit)
        for (reservation in expiredReservations) {
            expireReservation(reservation, now)
        }
        return expiredReservations.size
    }

    private fun claimUnitsWithLazyReclaim(
        menuId: Long,
        requestQuantity: Int,
        now: LocalDateTime,
    ): List<Int> {
        val claimed = stockReservationRepository.claimStockUnits(menuId, requestQuantity).toMutableList()
        if (claimed.size < requestQuantity) {
            val reclaimed = reclaimExpiredForMenu(menuId, now)
            if (reclaimed > 0) {
                val remainingNeeded = requestQuantity - claimed.size
                claimed.addAll(stockReservationRepository.claimStockUnits(menuId, remainingNeeded))
            }
        }
        if (claimed.size < requestQuantity) {
            throw CoreException(ErrorType.LIMITED_MENU_SOLD_OUT)
        }
        return claimed
    }

    private fun reclaimExpiredForMenu(menuId: Long, now: LocalDateTime): Int {
        val expiredReservations = stockReservationRepository.findExpiredReservationsByMenuIdWithSkipLocked(
            menuId = menuId,
            now = now,
            limit = LAZY_RECLAIM_LIMIT,
        )
        for (reservation in expiredReservations) {
            expireReservation(reservation, now)
        }
        return expiredReservations.size
    }

    private fun reclaimExpiredForPrincipal(
        menuId: Long,
        principalKey: String,
        purchaseDate: java.time.LocalDate,
        now: LocalDateTime,
    ): Int {
        val expiredReservations = stockReservationRepository.findExpiredReservationsByMenuIdAndPrincipalWithSkipLocked(
            menuId = menuId,
            principalKey = principalKey,
            purchaseDate = purchaseDate,
            now = now,
        )
        for (reservation in expiredReservations) {
            expireReservation(reservation, now)
        }
        return expiredReservations.size
    }

    private fun expireReservation(reservation: LimitedMenuStockReservation, now: LocalDateTime) {
        stockReservationRepository.saveReservation(reservation.markExpired(now))
        stockReservationRepository.releaseDailyPurchase(
            menuId = reservation.menuId,
            principalKey = reservation.principalKey,
            purchaseDate = reservation.purchaseDate,
            orderKey = reservation.orderKey,
        )
        stockReservationRepository.restoreStockUnits(reservation.menuId, reservation.unitSeqs)
    }

    private fun releaseReservation(reservation: LimitedMenuStockReservation, now: LocalDateTime) {
        stockReservationRepository.saveReservation(reservation.markReleased(now))
        stockReservationRepository.releaseDailyPurchase(
            menuId = reservation.menuId,
            principalKey = reservation.principalKey,
            purchaseDate = reservation.purchaseDate,
            orderKey = reservation.orderKey,
        )
        stockReservationRepository.restoreStockUnits(reservation.menuId, reservation.unitSeqs)
    }

    private fun findLimitedMenuPoliciesInOrder(menuQuantities: Map<Long, Int>): List<LimitedMenuPolicy> {
        if (menuQuantities.isEmpty()) return emptyList()
        val policies = limitedMenuFinder.getAllActivePolicies()
        val requestedIds = menuQuantities.keys
        return policies.filter { it.menuId in requestedIds }.sortedBy { it.menuId }
    }

    private fun findLimitedMenuIdsInOrder(menuQuantities: Map<Long, Int>): List<Long> {
        return findLimitedMenuPoliciesInOrder(menuQuantities).map { it.menuId }
    }

    companion object {
        const val DEFAULT_RESERVATION_TTL_MILLIS = 180_000L
        const val DEFAULT_RECLAIM_BATCH_SIZE = 100
        private const val LAZY_RECLAIM_LIMIT = 50
        private val SEOUL_ZONE_ID = ZoneId.of("Asia/Seoul")
    }
}
