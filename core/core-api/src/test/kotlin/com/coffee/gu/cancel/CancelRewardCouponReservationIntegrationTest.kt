package com.coffee.gu.cancel

import com.coffee.gu.CoreException
import com.coffee.gu.ErrorType
import com.coffee.gu.PGCancelResult
import com.coffee.gu.PGPayment
import com.coffee.gu.PaymentGateway
import com.coffee.gu.PaymentGatewayStatus
import com.coffee.gu.Principal
import com.coffee.gu.coupon.Coupon
import com.coffee.gu.coupon.IssuedCoupon
import com.coffee.gu.coupon.IssuedCouponManager
import com.coffee.gu.coupon.IssuedCouponRepository
import com.coffee.gu.enums.IssuedCouponState
import com.coffee.gu.enums.OrderState
import com.coffee.gu.enums.PaymentMethod
import com.coffee.gu.enums.PaymentState
import com.coffee.gu.enums.StampState
import com.coffee.gu.enums.StoreStatus
import com.coffee.gu.order.Order
import com.coffee.gu.order.OrderRepository
import com.coffee.gu.payment.Payment
import com.coffee.gu.payment.PaymentPreparer
import com.coffee.gu.payment.PaymentRepository
import com.coffee.gu.stamp.Stamp
import com.coffee.gu.stamp.StampCouponUsage
import com.coffee.gu.stamp.StampCouponUsageRepository
import com.coffee.gu.stamp.StampRepository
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
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.time.LocalDateTime
import java.util.UUID

@SpringBootTest
class CancelRewardCouponReservationIntegrationTest {

    @Autowired
    private lateinit var cancelService: CancelService

    @Autowired
    private lateinit var paymentPreparer: PaymentPreparer

    @Autowired
    private lateinit var issuedCouponManager: IssuedCouponManager

    @Autowired
    private lateinit var orderRepository: OrderRepository

    @Autowired
    private lateinit var paymentRepository: PaymentRepository

    @Autowired
    private lateinit var stampRepository: StampRepository

    @Autowired
    private lateinit var stampCouponUsageRepository: StampCouponUsageRepository

    @Autowired
    private lateinit var issuedCouponRepository: IssuedCouponRepository

    @Autowired
    private lateinit var storeRepository: StoreRepository

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @MockitoBean
    private lateinit var paymentGateway: PaymentGateway

    private val principal = Principal.user("U-CANCEL-RESERVE")
    private var storeId: Long = 0L

    @BeforeEach
    fun setUp() {
        jdbcTemplate.update(
            """
            INSERT INTO coupon (id, name, type, discount, expired_at, entity_status, created_at, updated_at)
            SELECT ?, '리워드 쿠폰', 'FREE_DRINK', 1800.00, '2030-12-31 23:59:59', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
            WHERE NOT EXISTS (SELECT 1 FROM coupon WHERE id = ?)
            """.trimIndent(),
            Coupon.REWARD_COUPON_MASTER_ID,
            Coupon.REWARD_COUPON_MASTER_ID,
        )
        val location = StoreLocation("서울 강남구", 37.5, 127.0)
        val salesInfo = SalesInformation(location, emptyList(), "02-1234-5678")
        val busiInfo = BusinessInformation("김사장", "구커피 강남점", "111-22-33333", "서울 강남구")
        storeId = storeRepository.save(Store(0L, "강남점", "GN-CANCEL", StoreStatus.OPEN, salesInfo, busiInfo)).id
    }

    @Test
    @DisplayName("주문 취소 시 PG 취소 호출 직전에 리워드 쿠폰이 PENDING_CANCEL로 선점되고, PG 성공 후 CANCELED로 확정된다")
    fun cancelReservesRewardCouponBeforePgCancelAndConfirmsAfterSuccess() {
        val (order, rewardCoupon) = setupPaidOrderWithRewardCoupon(IssuedCouponState.DOWNLOADED)
        var couponStateDuringPgCall: IssuedCouponState? = null

        given(paymentGateway.cancel(any())).willAnswer {
            couponStateDuringPgCall = findCouponState(rewardCoupon.id)
            PGCancelResult()
        }

        cancelService.cancel(order)

        assertThat(couponStateDuringPgCall).isEqualTo(IssuedCouponState.PENDING_CANCEL)
        assertThat(findCouponState(rewardCoupon.id)).isEqualTo(IssuedCouponState.CANCELED)
    }

    @Test
    @DisplayName("PG 취소 API 호출이 실패하면 PENDING_CANCEL로 선점했던 리워드 쿠폰이 DOWNLOADED로 원복된다")
    fun cancelRollsBackPendingCancelCouponWhenPgCancelFails() {
        val (order, rewardCoupon) = setupPaidOrderWithRewardCoupon(IssuedCouponState.DOWNLOADED)
        given(paymentGateway.cancel(any())).willThrow(RuntimeException("PG 취소 통신 장애"))

        assertThatThrownBy { cancelService.cancel(order) }
            .isInstanceOf(RuntimeException::class.java)
            .hasMessageContaining("PG 취소 통신 장애")

        assertThat(findCouponState(rewardCoupon.id)).isEqualTo(IssuedCouponState.DOWNLOADED)
    }

    @Test
    @DisplayName("취소 선점(PENDING_CANCEL) 중인 리워드 쿠폰으로 다른 주문 결제를 시도하면 PaymentPreparer와 IssuedCouponManager 모두에서 차단된다")
    fun pendingCancelRewardCouponCannotBeUsedForAnotherPayment() {
        val (order1, rewardCoupon) = setupPaidOrderWithRewardCoupon(IssuedCouponState.DOWNLOADED)

        val order2Key = "ORDER-PAY2-${UUID.randomUUID()}"
        val order2 = Order(order2Key, "아메리카노 1잔", principal, storeId, BigDecimal("4500.00"), OrderState.CREATED, emptyList())
        orderRepository.create(order2)
        paymentRepository.save(
            Payment(
                id = 0L,
                principal = principal,
                orderKey = order2Key,
                originalAmount = BigDecimal("4500.00"),
                issuedCouponId = rewardCoupon.id,
                couponDiscount = BigDecimal("4500.00"),
                amount = BigDecimal.ZERO,
                state = PaymentState.READY,
                externalPaymentKey = null,
                method = null,
                paidAt = null,
                approveCode = null,
            ),
        )

        var preparerBlocked = false
        var managerUseBlocked = false
        given(paymentGateway.cancel(any())).willAnswer {
            // PG 취소 API 진행 중(리워드 쿠폰은 PENDING_CANCEL 상태)에 주문 2가 결제 진입을 시도하는 경합 시뮬레이션
            try {
                paymentPreparer.prepare(
                    order2,
                    PGPayment("PG-KEY-2", order2Key, BigDecimal.ZERO, PaymentGatewayStatus.READY),
                )
            } catch (e: CoreException) {
                preparerBlocked = e.errorType == ErrorType.INVALID_REQUEST
            }

            try {
                transactionTemplate.executeWithoutResult {
                    issuedCouponManager.use(principal, rewardCoupon.id)
                }
            } catch (e: CoreException) {
                managerUseBlocked = e.errorType == ErrorType.INVALID_REQUEST
            }
            PGCancelResult()
        }

        cancelService.cancel(order1)

        assertThat(preparerBlocked).isTrue()
        assertThat(managerUseBlocked).isTrue()
        assertThat(findCouponState(rewardCoupon.id)).isEqualTo(IssuedCouponState.CANCELED)
    }

    @Test
    @DisplayName("리워드 쿠폰이 이미 USED 상태이면 PG 취소 API를 호출하기 전에 취소 요청을 거절한다")
    fun cancelRejectsBeforeCallingPgWhenRewardCouponAlreadyUsed() {
        val (order, _) = setupPaidOrderWithRewardCoupon(IssuedCouponState.USED)

        assertThatThrownBy { cancelService.cancel(order) }
            .isInstanceOf(CoreException::class.java)
            .extracting("errorType")
            .isEqualTo(ErrorType.INVALID_REQUEST)

        verify(paymentGateway, never()).cancel(any())
    }

    private fun setupPaidOrderWithRewardCoupon(couponState: IssuedCouponState): Pair<Order, IssuedCoupon> {
        val orderKey = "ORDER-CANCEL-${UUID.randomUUID()}"
        val amount = BigDecimal("45000.00")
        val order = Order(orderKey, "아메리카노 10잔", principal, storeId, amount, OrderState.PAID, emptyList())
        orderRepository.create(order)
        paymentRepository.save(
            Payment(
                id = 0L,
                principal = principal,
                orderKey = orderKey,
                originalAmount = amount,
                issuedCouponId = null,
                couponDiscount = null,
                amount = amount,
                state = PaymentState.SUCCESS,
                externalPaymentKey = "PG-KEY-$orderKey",
                method = PaymentMethod.CARD,
                paidAt = LocalDateTime.now(),
                approveCode = "APPR-001",
            ),
        )

        val rewardCoupon = issuedCouponRepository.save(
            IssuedCoupon(
                id = 0L,
                principal = principal,
                state = couponState,
                coupon = Coupon.rewardCoupon(),
                issueKey = IssuedCoupon.stampRewardIssueKey("EVT-$orderKey", 1),
            ),
        )
        val usedStamp = stampRepository.saveAll(
            listOf(
                Stamp(
                    id = 0L,
                    orderKey = orderKey,
                    principal = principal,
                    state = StampState.USED,
                    createdAt = LocalDateTime.now(),
                    expiredAt = LocalDateTime.now().plusDays(30),
                ),
            ),
        ).first()
        stampCouponUsageRepository.saveAll(listOf(StampCouponUsage.create(usedStamp.id, rewardCoupon.id, LocalDateTime.now())))

        return order to rewardCoupon
    }

    private fun findCouponState(issuedCouponId: Long): IssuedCouponState {
        val state = jdbcTemplate.queryForObject(
            "SELECT state FROM issued_coupon WHERE id = ?",
            String::class.java,
            issuedCouponId,
        )
        return IssuedCouponState.valueOf(state!!)
    }
}
