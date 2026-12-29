package com.coffee.gu.menu

import com.coffee.gu.CoreException
import com.coffee.gu.ErrorType
import com.coffee.gu.PGConfirmResult
import com.coffee.gu.PGPayment
import com.coffee.gu.PaymentGateway
import com.coffee.gu.PaymentGatewayStatus
import com.coffee.gu.Principal
import com.coffee.gu.TestApplication
import com.coffee.gu.cancel.CancelService
import com.coffee.gu.enums.MenuType
import com.coffee.gu.enums.OrderState
import com.coffee.gu.enums.PaymentMethod
import com.coffee.gu.enums.PaymentState
import com.coffee.gu.enums.StoreStatus
import com.coffee.gu.order.NewOrder
import com.coffee.gu.order.NewOrderLine
import com.coffee.gu.order.OrderService
import com.coffee.gu.payment.PaymentDiscount
import com.coffee.gu.payment.PaymentRepository
import com.coffee.gu.payment.PaymentService
import com.coffee.gu.store.BusinessInformation
import com.coffee.gu.store.SalesInformation
import com.coffee.gu.store.Store
import com.coffee.gu.store.StoreLocation
import com.coffee.gu.store.StoreRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.kotlin.any
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest(classes = [TestApplication::class])
@ActiveProfiles("local")
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class LimitedMenuPurchaseEventIntegrationTest {

    @Autowired
    private lateinit var orderService: OrderService

    @Autowired
    private lateinit var paymentService: PaymentService

    @Autowired
    private lateinit var cancelService: CancelService

    @Autowired
    private lateinit var limitedMenuFinder: LimitedMenuFinder

    @Autowired
    private lateinit var limitedMenuStockManager: LimitedMenuStockManager

    @Autowired
    private lateinit var limitedMenuJpaRepository: LimitedMenuJpaRepository

    @Autowired
    private lateinit var stockUnitJpaRepository: LimitedMenuStockUnitJpaRepository

    @Autowired
    private lateinit var menuJpaRepository: MenuJpaRepository

    @Autowired
    private lateinit var storeRepository: StoreRepository

    @Autowired
    private lateinit var paymentRepository: PaymentRepository

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @MockitoBean
    private lateinit var paymentGateway: PaymentGateway

    private var storeId: Long = 0L
    private var limitedMenuId: Long = 0L
    private val menuPrice = BigDecimal("45000.00")

    @BeforeEach
    fun setUp() {
        val location = StoreLocation("서울 강남구", 37.5, 127.0)
        val salesInfo = SalesInformation(location, emptyList(), "02-123-4567")
        val busiInfo = BusinessInformation("홍길동", "구커피 강남점", "123-45-67890", "서울 강남구")
        val savedStore = storeRepository.save(Store(0L, "강남점", "GN01", StoreStatus.OPEN, salesInfo, busiInfo))
        storeId = savedStore.id

        val collaboratorTumbler = MenuEntity(
            name = "한정판 콜라보 텀블러",
            type = MenuType.MD,
            costPrice = BigDecimal("20000.00"),
            salesPrice = menuPrice,
            description = "선착순 한정판 MD",
        )
        collaboratorTumbler.active()
        val savedMenu = menuJpaRepository.saveAndFlush(collaboratorTumbler)
        limitedMenuId = savedMenu.id
    }

    private fun registerLimitedMenu(totalQuantity: Int, maxPurchasePerUser: Int = 1) {
        limitedMenuJpaRepository.saveAndFlush(
            LimitedMenuEntity(
                menuId = limitedMenuId,
                totalQuantity = totalQuantity,
                maxPurchasePerUser = maxPurchasePerUser,
            ),
        )
        val units = (1..totalQuantity).map { seq ->
            LimitedMenuStockUnitEntity(menuId = limitedMenuId, unitSeq = seq)
        }
        stockUnitJpaRepository.saveAllAndFlush(units)
    }

    private fun forceExpireOrder(orderKey: String) {
        val expiredTime = LocalDateTime.now(ZoneId.of("Asia/Seoul")).minusMinutes(5)
        jdbcTemplate.update(
            "UPDATE limited_menu_reservation SET expires_at = ? WHERE order_key = ? AND menu_id = ?",
            Timestamp.valueOf(expiredTime),
            orderKey,
            limitedMenuId,
        )
    }

    @Test
    @DisplayName("시나리오 1: 한정 수량 10개인 MD 메뉴에 100명이 동시에 주문 요청 시 정확히 10명만 재고 선점에 성공하고 90명은 LIMITED_MENU_SOLD_OUT으로 즉시 차단된다")
    fun concurrentOrderReservation_Only10SucceedAnd90FailWithSoldOut() {
        registerLimitedMenu(totalQuantity = 10)
        val threadCount = 100
        val executor = Executors.newFixedThreadPool(32)
        val startLatch = CountDownLatch(1)
        val doneLatch = CountDownLatch(threadCount)

        val reservedSuccessCount = AtomicInteger(0)
        val soldOutFailCount = AtomicInteger(0)
        val unexpectedFailCount = AtomicInteger(0)

        for (i in 1..threadCount) {
            executor.submit {
                try {
                    startLatch.await()
                    val principal = Principal.user("USER-$i")
                    val newOrder = NewOrder(
                        principal = principal,
                        storeId = storeId,
                        lines = listOf(NewOrderLine(limitedMenuId, 1L)),
                    )
                    orderService.create(newOrder)
                    reservedSuccessCount.incrementAndGet()
                } catch (e: CoreException) {
                    if (e.errorType == ErrorType.LIMITED_MENU_SOLD_OUT) {
                        soldOutFailCount.incrementAndGet()
                    } else {
                        unexpectedFailCount.incrementAndGet()
                    }
                } catch (e: Exception) {
                    unexpectedFailCount.incrementAndGet()
                } finally {
                    doneLatch.countDown()
                }
            }
        }

        startLatch.countDown()
        doneLatch.await()
        executor.shutdown()

        assertThat(unexpectedFailCount.get()).isEqualTo(0)
        assertThat(reservedSuccessCount.get()).isEqualTo(10)
        assertThat(soldOutFailCount.get()).isEqualTo(90)
        assertThat(limitedMenuStockManager.getAvailableStock(limitedMenuId)).isEqualTo(0)
        assertThat(stockUnitJpaRepository.countByMenuId(limitedMenuId)).isEqualTo(0L)
    }

    @Test
    @DisplayName("시나리오 2 (2단계 결제 사전 차단): User A의 선점 TTL이 만료되면 User B가 실시간 Lazy Reclaim으로 회수해 결제에 성공하고, 뒤늦게 돌아온 User A는 외부 PG 승인 호출 자체가 차단된다")
    fun whenReservationTtlExpires_NextUserClaimsAndOriginalUserIsBlockedBeforePgConfirm() {
        registerLimitedMenu(totalQuantity = 1)
        val userA = Principal.user("USER-A")
        val userB = Principal.user("USER-B")

        val orderKeyA = orderService.create(
            NewOrder(userA, storeId, listOf(NewOrderLine(limitedMenuId, 1L))),
        )
        val orderA = orderService.getOrder(orderKeyA)
        paymentService.create(orderA, PaymentDiscount.of(emptyList(), null, menuPrice))
        assertThat(limitedMenuStockManager.getAvailableStock(limitedMenuId)).isEqualTo(0)

        forceExpireOrder(orderKeyA)

        // 스케줄러 대기 없이 User B가 주문 생성 시 Lazy Reclaim으로 즉시 재고를 회수하여 선점 및 결제 완료
        val orderKeyB = orderService.create(
            NewOrder(userB, storeId, listOf(NewOrderLine(limitedMenuId, 1L))),
        )
        val orderB = orderService.getOrder(orderKeyB)
        paymentService.create(orderB, PaymentDiscount.of(emptyList(), null, menuPrice))

        given(paymentGateway.getByOrderKey(orderKeyB))
            .willReturn(PGPayment("PG-KEY-B", orderKeyB, menuPrice, PaymentGatewayStatus.IN_PROGRESS))
        given(paymentGateway.confirm(any()))
            .willReturn(PGConfirmResult.success(orderKeyB, "PG-KEY-B", PaymentMethod.CARD, "APPR-B", LocalDateTime.now()))

        val approvalResultB = paymentService.approve(orderB)
        assertThat(approvalResultB.paymentState).isEqualTo(PaymentState.SUCCESS)
        assertThat(limitedMenuFinder.getByMenuId(limitedMenuId).soldQuantity).isEqualTo(1)

        given(paymentGateway.getByOrderKey(orderKeyA))
            .willReturn(PGPayment("PG-KEY-A", orderKeyA, menuPrice, PaymentGatewayStatus.IN_PROGRESS))

        assertThatThrownBy {
            paymentService.approve(orderA)
        }
            .isInstanceOf(CoreException::class.java)
            .extracting("errorType")
            .isEqualTo(ErrorType.LIMITED_MENU_RESERVATION_EXPIRED)

        verify(paymentGateway, times(1)).confirm(any())
        verify(paymentGateway, never()).cancel(any())

        val paymentA = paymentRepository.findByOrderKey(orderKeyA)
        assertThat(paymentA.state).isEqualTo(PaymentState.FAILED)
        assertThat(limitedMenuFinder.getByMenuId(limitedMenuId).soldQuantity).isEqualTo(1)
    }

    @Test
    @DisplayName("시나리오 3 (1단계 자동 승인 PG 사후 자동 환불): 선점 TTL이 만료된 뒤 이미 PG에서 승인 완료(DONE)된 상태로 도착하면 즉시 PG 취소를 호출해 자동 환불한다")
    fun whenOneClickPgAlreadyApprovedAfterTtlExpiry_ShouldImmediatelyAutoCancelPayment() {
        registerLimitedMenu(totalQuantity = 1)
        val userA = Principal.user("USER-A")

        val orderKeyA = orderService.create(
            NewOrder(userA, storeId, listOf(NewOrderLine(limitedMenuId, 1L))),
        )
        val orderA = orderService.getOrder(orderKeyA)
        paymentService.create(orderA, PaymentDiscount.of(emptyList(), null, menuPrice))

        forceExpireOrder(orderKeyA)

        given(paymentGateway.getByOrderKey(orderKeyA))
            .willReturn(PGPayment("PG-KEY-AUTO-A", orderKeyA, menuPrice, PaymentGatewayStatus.DONE))

        assertThatThrownBy {
            paymentService.approve(orderA)
        }
            .isInstanceOf(CoreException::class.java)
            .extracting("errorType")
            .isEqualTo(ErrorType.LIMITED_MENU_OVERSOLD_AUTO_CANCELED)

        verify(paymentGateway, times(1)).cancel(any())
        verify(paymentGateway, never()).confirm(any())

        val paymentA = paymentRepository.findByOrderKey(orderKeyA)
        assertThat(paymentA.state).isEqualTo(PaymentState.FAILED)
        assertThat(limitedMenuFinder.getByMenuId(limitedMenuId).soldQuantity).isEqualTo(0)
        assertThat(limitedMenuStockManager.getAvailableStock(limitedMenuId)).isEqualTo(1)
    }

    @Test
    @DisplayName("시나리오 4: 결제 완료 후 주문을 취소하면 단일 트랜잭션에서 단위 재고 풀과 당일 구매 제한이 복구되어 다음 유저가 구매할 수 있다")
    fun whenPaidLimitedMenuOrderIsCanceled_StockAndSoldQuantityAreRestored() {
        registerLimitedMenu(totalQuantity = 1)
        val userA = Principal.user("USER-A")
        val userB = Principal.user("USER-B")

        val orderKeyA = orderService.create(
            NewOrder(userA, storeId, listOf(NewOrderLine(limitedMenuId, 1L))),
        )
        val orderA = orderService.getOrder(orderKeyA)
        paymentService.create(orderA, PaymentDiscount.of(emptyList(), null, menuPrice))

        given(paymentGateway.getByOrderKey(orderKeyA))
            .willReturn(PGPayment("PG-KEY-A", orderKeyA, menuPrice, PaymentGatewayStatus.IN_PROGRESS))
        given(paymentGateway.confirm(any()))
            .willReturn(PGConfirmResult.success(orderKeyA, "PG-KEY-A", PaymentMethod.CARD, "APPR-A", LocalDateTime.now()))
        given(paymentGateway.cancel(any()))
            .willReturn(com.coffee.gu.PGCancelResult(transactionKey = "CANCEL-TX-A", canceledAmount = menuPrice))

        paymentService.approve(orderA)
        assertThat(limitedMenuFinder.getByMenuId(limitedMenuId).soldQuantity).isEqualTo(1)
        assertThat(limitedMenuStockManager.getAvailableStock(limitedMenuId)).isEqualTo(0)

        val paidOrderA = orderService.getOrder(orderKeyA, OrderState.PAID)
        cancelService.cancel(paidOrderA)

        assertThat(limitedMenuFinder.getByMenuId(limitedMenuId).soldQuantity).isEqualTo(0)
        assertThat(limitedMenuStockManager.getAvailableStock(limitedMenuId)).isEqualTo(1)
        assertThat(stockUnitJpaRepository.countByMenuId(limitedMenuId)).isEqualTo(1L)

        val orderKeyB = orderService.create(
            NewOrder(userB, storeId, listOf(NewOrderLine(limitedMenuId, 1L))),
        )
        assertThat(orderKeyB).isNotBlank()
        assertThat(limitedMenuStockManager.getAvailableStock(limitedMenuId)).isEqualTo(0)
    }

    @Test
    @DisplayName("시나리오 5: 동일 유저가 당일 중복 주문 시 트랜잭션이 롤백되어 단위 재고가 유실되지 않고, 만료 배치 회수 후에는 재구매가 가능하다")
    fun duplicatePurchaseRollsBackAtomically_andExpiredBatchReclaimAllowsRepurchase() {
        registerLimitedMenu(totalQuantity = 2)
        val userA = Principal.user("USER-DUP")

        val firstOrderKey = orderService.create(
            NewOrder(userA, storeId, listOf(NewOrderLine(limitedMenuId, 1L))),
        )
        assertThat(stockUnitJpaRepository.countByMenuId(limitedMenuId)).isEqualTo(1L)

        // 당일 중복 주문 시도 -> ALREADY_PURCHASED 예외와 함께 stock_unit 삭제가 롤백되어 여전히 1개 유지
        assertThatThrownBy {
            orderService.create(NewOrder(userA, storeId, listOf(NewOrderLine(limitedMenuId, 1L))))
        }
            .isInstanceOf(CoreException::class.java)
            .extracting("errorType")
            .isEqualTo(ErrorType.LIMITED_MENU_ALREADY_PURCHASED)

        assertThat(stockUnitJpaRepository.countByMenuId(limitedMenuId)).isEqualTo(1L)

        // 첫 주문 만료 후 배치 회수 실행 -> 단위 행 2개로 완전 복구 + 동일 유저 재주문 가능
        forceExpireOrder(firstOrderKey)
        val reclaimed = limitedMenuStockManager.reclaimExpiredBatch()
        assertThat(reclaimed).isEqualTo(1)
        assertThat(stockUnitJpaRepository.countByMenuId(limitedMenuId)).isEqualTo(2L)

        val secondOrderKey = orderService.create(
            NewOrder(userA, storeId, listOf(NewOrderLine(limitedMenuId, 1L))),
        )
        assertThat(secondOrderKey).isNotBlank()
        assertThat(stockUnitJpaRepository.countByMenuId(limitedMenuId)).isEqualTo(1L)
    }
}
