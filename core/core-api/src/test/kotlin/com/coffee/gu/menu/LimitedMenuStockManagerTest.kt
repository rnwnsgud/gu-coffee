package com.coffee.gu.menu

import com.coffee.gu.CoreException
import com.coffee.gu.ErrorType
import com.coffee.gu.enums.LimitedMenuReservationStatus
import com.coffee.gu.enums.LimitedMenuStockConfirmationResult
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.BDDMockito.then
import org.mockito.Mockito.inOrder
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import java.time.LocalDateTime

class LimitedMenuStockManagerTest {

    private val limitedMenuFinder: LimitedMenuFinder = mock()
    private val stockReservationRepository: LimitedMenuStockReservationRepository = mock()

    private val manager = LimitedMenuStockManager(
        limitedMenuFinder = limitedMenuFinder,
        stockReservationRepository = stockReservationRepository,
    )

    private val fixedNow = LocalDateTime.of(2026, 12, 24, 15, 0, 0)

    @BeforeEach
    fun setUp() {
        given(limitedMenuFinder.getAllActivePolicies()).willReturn(
            listOf(
                LimitedMenuPolicy(100L, 1),
                LimitedMenuPolicy(200L, 1),
            ),
        )
    }

    private fun sampleTarget(orderKey: String, menuQuantities: Map<Long, Int>): LimitedMenuStockTarget {
        return LimitedMenuStockTarget(orderKey = orderKey, menuQuantities = menuQuantities)
    }

    @Test
    @DisplayName("주문서에 한정 메뉴가 없으면 예약하지 않고 즉시 반환한다")
    fun reserveIfLimited_emptyLimitedMenus_doesNothing() {
        manager.reserveIfLimited(
            orderKey = "ORD-001",
            principalKey = "USER-001",
            menuQuantities = mapOf(1L to 2),
            now = fixedNow,
        )

        then(stockReservationRepository).shouldHaveNoInteractions()
    }

    @Test
    @DisplayName("1인당 최대 구매 수량을 초과하면 LIMITED_MENU_EXCEED_MAX_PURCHASE_QUANTITY 예외가 발생한다")
    fun reserveIfLimited_exceedsMaxPurchasePerUser_throwsException() {
        assertThatThrownBy {
            manager.reserveIfLimited(
                orderKey = "ORD-001",
                principalKey = "USER-001",
                menuQuantities = mapOf(100L to 2),
                now = fixedNow,
            )
        }.isInstanceOf(CoreException::class.java)
            .hasFieldOrPropertyWithValue("errorType", ErrorType.LIMITED_MENU_EXCEED_MAX_PURCHASE_QUANTITY)

        then(stockReservationRepository).shouldHaveNoInteractions()
    }

    @Test
    @DisplayName("단위 행이 충분하면 [stock_unit 점유 -> daily_purchase 선점 -> reservation 저장] 순으로 예약된다")
    fun reserveIfLimited_singleItem_success() {
        given(stockReservationRepository.findByOrderKeyAndMenuId("ORD-001", 100L)).willReturn(null)
        given(stockReservationRepository.claimStockUnits(100L, 1)).willReturn(listOf(1))
        given(stockReservationRepository.tryClaimDailyPurchase(100L, "USER-001", fixedNow.toLocalDate(), "ORD-001"))
            .willReturn(true)
        given(stockReservationRepository.saveReservation(any())).willAnswer { it.arguments[0] }

        manager.reserveIfLimited(
            orderKey = "ORD-001",
            principalKey = "USER-001",
            menuQuantities = mapOf(100L to 1),
            now = fixedNow,
        )

        val order = inOrder(stockReservationRepository)
        order.verify(stockReservationRepository).claimStockUnits(100L, 1)
        order.verify(stockReservationRepository).tryClaimDailyPurchase(100L, "USER-001", fixedNow.toLocalDate(), "ORD-001")
        order.verify(stockReservationRepository).saveReservation(any())
    }

    @Test
    @DisplayName("단위 행 부족 시 만료 예약을 Lazy Reclaim한 뒤 재점유에 성공한다")
    fun reserveIfLimited_whenStockUnitsEmpty_reclaimsExpiredAndSucceeds() {
        val expiredReservation = LimitedMenuStockReservation(
            id = 10L,
            orderKey = "ORD-EXPIRED",
            menuId = 100L,
            principalKey = "USER-OLD",
            quantity = 1,
            unitSeqs = listOf(1),
            status = LimitedMenuReservationStatus.RESERVED,
            purchaseDate = fixedNow.toLocalDate(),
            expiresAt = fixedNow.minusSeconds(10),
        )
        given(stockReservationRepository.findByOrderKeyAndMenuId("ORD-NEW", 100L)).willReturn(null)
        given(stockReservationRepository.claimStockUnits(100L, 1))
            .willReturn(emptyList())
            .willReturn(listOf(1))
        given(stockReservationRepository.findExpiredReservationsByMenuIdWithSkipLocked(eq(100L), eq(fixedNow), any()))
            .willReturn(listOf(expiredReservation))
        given(stockReservationRepository.tryClaimDailyPurchase(100L, "USER-NEW", fixedNow.toLocalDate(), "ORD-NEW"))
            .willReturn(true)
        given(stockReservationRepository.saveReservation(any())).willAnswer { it.arguments[0] }

        manager.reserveIfLimited(
            orderKey = "ORD-NEW",
            principalKey = "USER-NEW",
            menuQuantities = mapOf(100L to 1),
            now = fixedNow,
        )

        then(stockReservationRepository).should().releaseDailyPurchase(
            100L,
            "USER-OLD",
            fixedNow.toLocalDate(),
            "ORD-EXPIRED",
        )
        then(stockReservationRepository).should().restoreStockUnits(100L, listOf(1))
    }

    @Test
    @DisplayName("재고 부족 및 만료 회수 대상도 없으면 LIMITED_MENU_SOLD_OUT 예외를 던진다")
    fun reserveIfLimited_soldOut_throwsException() {
        given(stockReservationRepository.findByOrderKeyAndMenuId("ORD-001", 100L)).willReturn(null)
        given(stockReservationRepository.claimStockUnits(100L, 1)).willReturn(emptyList())
        given(stockReservationRepository.findExpiredReservationsByMenuIdWithSkipLocked(eq(100L), eq(fixedNow), any()))
            .willReturn(emptyList())

        assertThatThrownBy {
            manager.reserveIfLimited(
                orderKey = "ORD-001",
                principalKey = "USER-001",
                menuQuantities = mapOf(100L to 1),
                now = fixedNow,
            )
        }.isInstanceOf(CoreException::class.java)
            .hasFieldOrPropertyWithValue("errorType", ErrorType.LIMITED_MENU_SOLD_OUT)
    }

    @Test
    @DisplayName("당일 이미 유효한 구매 이력이 있으면 LIMITED_MENU_ALREADY_PURCHASED 예외를 던진다")
    fun reserveIfLimited_alreadyPurchased_throwsException() {
        given(stockReservationRepository.findByOrderKeyAndMenuId("ORD-002", 100L)).willReturn(null)
        given(stockReservationRepository.claimStockUnits(100L, 1)).willReturn(listOf(2))
        given(stockReservationRepository.tryClaimDailyPurchase(100L, "USER-001", fixedNow.toLocalDate(), "ORD-002"))
            .willReturn(false)
        given(
            stockReservationRepository.findExpiredReservationsByMenuIdAndPrincipalWithSkipLocked(
                100L,
                "USER-001",
                fixedNow.toLocalDate(),
                fixedNow,
            ),
        ).willReturn(emptyList())

        assertThatThrownBy {
            manager.reserveIfLimited(
                orderKey = "ORD-002",
                principalKey = "USER-001",
                menuQuantities = mapOf(100L to 1),
                now = fixedNow,
            )
        }.isInstanceOf(CoreException::class.java)
            .hasFieldOrPropertyWithValue("errorType", ErrorType.LIMITED_MENU_ALREADY_PURCHASED)
    }

    @Test
    @DisplayName("beginConfirmationIfLimited는 여러 한정 메뉴 중 하나가 만료되면 앞선 메뉴를 해제하고 EXPIRED를 반환한다")
    fun beginConfirmationIfLimited_oneExpired_releasesLockedAndReturnsExpired() {
        val target = sampleTarget("ORD-001", mapOf(100L to 1, 200L to 1))
        val valid100 = LimitedMenuStockReservation(
            id = 1L,
            orderKey = "ORD-001",
            menuId = 100L,
            principalKey = "USER-001",
            quantity = 1,
            unitSeqs = listOf(1),
            status = LimitedMenuReservationStatus.RESERVED,
            purchaseDate = fixedNow.toLocalDate(),
            expiresAt = fixedNow.plusMinutes(2),
        )
        val expired200 = LimitedMenuStockReservation(
            id = 2L,
            orderKey = "ORD-001",
            menuId = 200L,
            principalKey = "USER-001",
            quantity = 1,
            unitSeqs = listOf(1),
            status = LimitedMenuReservationStatus.RESERVED,
            purchaseDate = fixedNow.toLocalDate(),
            expiresAt = fixedNow.minusSeconds(1),
        )
        given(stockReservationRepository.findByOrderKeyAndMenuIdWithLock("ORD-001", 100L)).willReturn(valid100)
        given(stockReservationRepository.findByOrderKeyAndMenuIdWithLock("ORD-001", 200L)).willReturn(expired200)
        given(stockReservationRepository.saveReservation(any())).willAnswer { it.arguments[0] }

        val result = manager.beginConfirmationIfLimited(target, fixedNow)

        assertThat(result).isEqualTo(LimitedMenuStockConfirmationResult.EXPIRED)
        then(stockReservationRepository).should().restoreStockUnits(100L, listOf(1))
        then(stockReservationRepository).should().restoreStockUnits(200L, listOf(1))
    }

    @Test
    @DisplayName("활성 정책이 역순이어도 confirmReservationIfLimited와 releaseIfLimited는 항상 menuId 오름차순으로 락을 획득한다")
    fun confirmAndRelease_alwaysFollowAscendingMenuIdOrder() {
        given(limitedMenuFinder.getAllActivePolicies()).willReturn(
            listOf(
                LimitedMenuPolicy(200L, 1),
                LimitedMenuPolicy(100L, 1),
            ),
        )
        val target = sampleTarget("ORD-ORDER-TEST", mapOf(200L to 1, 100L to 1))
        val res100 = LimitedMenuStockReservation(
            id = 1L,
            orderKey = target.orderKey,
            menuId = 100L,
            principalKey = "USER-001",
            quantity = 1,
            unitSeqs = listOf(1),
            status = LimitedMenuReservationStatus.CONFIRMING,
            purchaseDate = fixedNow.toLocalDate(),
            expiresAt = fixedNow.plusMinutes(2),
        )
        val res200 = LimitedMenuStockReservation(
            id = 2L,
            orderKey = target.orderKey,
            menuId = 200L,
            principalKey = "USER-001",
            quantity = 1,
            unitSeqs = listOf(1),
            status = LimitedMenuReservationStatus.CONFIRMING,
            purchaseDate = fixedNow.toLocalDate(),
            expiresAt = fixedNow.plusMinutes(2),
        )
        given(stockReservationRepository.findByOrderKeyAndMenuIdWithLock(target.orderKey, 100L)).willReturn(res100)
        given(stockReservationRepository.findByOrderKeyAndMenuIdWithLock(target.orderKey, 200L)).willReturn(res200)
        given(stockReservationRepository.saveReservation(any())).willAnswer { it.arguments[0] }

        manager.confirmReservationIfLimited(target, fixedNow)
        manager.releaseIfLimited(target, fixedNow)

        val lockOrder = inOrder(stockReservationRepository)
        lockOrder.verify(stockReservationRepository).findByOrderKeyAndMenuIdWithLock(target.orderKey, 100L)
        lockOrder.verify(stockReservationRepository).findByOrderKeyAndMenuIdWithLock(target.orderKey, 200L)
        lockOrder.verify(stockReservationRepository).findByOrderKeyAndMenuIdWithLock(target.orderKey, 100L)
        lockOrder.verify(stockReservationRepository).findByOrderKeyAndMenuIdWithLock(target.orderKey, 200L)
    }

    @Test
    @DisplayName("reclaimExpiredBatch는 만료 예약을 SKIP LOCKED로 조회해 EXPIRED 전환 및 단위 행을 복구한다")
    fun reclaimExpiredBatch_expiresAndRestoresUnits() {
        val expired = LimitedMenuStockReservation(
            id = 99L,
            orderKey = "ORD-BATCH-1",
            menuId = 100L,
            principalKey = "USER-9",
            quantity = 1,
            unitSeqs = listOf(5),
            status = LimitedMenuReservationStatus.RESERVED,
            purchaseDate = fixedNow.toLocalDate(),
            expiresAt = fixedNow.minusMinutes(1),
        )
        given(stockReservationRepository.findExpiredReservationsWithSkipLocked(fixedNow, 100))
            .willReturn(listOf(expired))
        given(stockReservationRepository.saveReservation(any())).willAnswer { it.arguments[0] }

        val count = manager.reclaimExpiredBatch(fixedNow, 100)

        assertThat(count).isEqualTo(1)
        then(stockReservationRepository).should().releaseDailyPurchase(100L, "USER-9", fixedNow.toLocalDate(), "ORD-BATCH-1")
        then(stockReservationRepository).should().restoreStockUnits(100L, listOf(5))
    }

    @Test
    @DisplayName("getAvailableStock은 남은 단위 행 수와 미회수 만료 예약 수량을 합산한다")
    fun getAvailableStock_combinesUnitsAndExpiredReserved() {
        given(stockReservationRepository.countAvailableStockUnits(100L)).willReturn(3)
        given(stockReservationRepository.sumExpiredReservedQuantityByMenuId(100L, fixedNow)).willReturn(2)

        assertThat(manager.getAvailableStock(100L, fixedNow)).isEqualTo(5)
        then(limitedMenuFinder).should(never()).getByMenuId(any())
    }
}
