package com.coffee.gu.support.pg

import com.coffee.gu.CancelEvent
import com.coffee.gu.PGPayment
import com.coffee.gu.PaymentGatewayStatus
import com.coffee.gu.Principal
import com.coffee.gu.cancel.CancelService
import com.coffee.gu.cancel.CancelTxHandler
import com.coffee.gu.enums.OrderState
import com.coffee.gu.enums.PaymentMethod
import com.coffee.gu.enums.PaymentState
import com.coffee.gu.order.Order
import com.coffee.gu.order.OrderReader
import com.coffee.gu.payment.Payment
import com.coffee.gu.payment.PaymentCompleter
import com.coffee.gu.payment.PaymentGatewayProcessor
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.BDDMockito.given
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import java.math.BigDecimal
import java.time.LocalDateTime

@ExtendWith(MockitoExtension::class)
class PaymentRecoverSchedulerTest {

    @Mock
    private lateinit var paymentRecoveryProcessor: PaymentRecoveryProcessor

    @Mock
    private lateinit var orderReader: OrderReader

    @Mock
    private lateinit var paymentGatewayProcessor: PaymentGatewayProcessor

    @Mock
    private lateinit var paymentCompleter: PaymentCompleter

    @Mock
    private lateinit var cancelService: CancelService

    @Mock
    private lateinit var cancelTxHandler: CancelTxHandler

    @InjectMocks
    private lateinit var scheduler: PaymentRecoverScheduler

    private lateinit var pendingPayment: Payment
    private lateinit var order: Order

    @BeforeEach
    fun setUp() {
        pendingPayment = Payment(
            id = 1L,
            principal = Principal.user("U1"),
            orderKey = "ORDER-REC-1",
            originalAmount = BigDecimal.valueOf(10000),
            issuedCouponId = null,
            couponDiscount = BigDecimal.ZERO,
            amount = BigDecimal.valueOf(10000),
            state = PaymentState.PENDING_PG,
            externalPaymentKey = "PAY-KEY-1",
            method = PaymentMethod.CARD,
            paidAt = null,
            approveCode = null,
            createdAt = LocalDateTime.now(),
            retryCount = 0,
        )

        order = Order("ORDER-REC-1", "Coffee", Principal.user("U1"), 1L, BigDecimal.valueOf(10000), OrderState.CREATED, emptyList())
    }

    @Test
    @DisplayName("PENDING_PG: PG 상태가 DONE인 경우 추가 승인요청 없이 결제를 완료 처리한다")
    fun schedule_WhenPgPaymentStatusIsDone_ShouldCompleteWithoutApprovePayment() {
        given(paymentRecoveryProcessor.claimPendingPayments(PaymentRecoverScheduler.LIMIT)).willReturn(listOf(pendingPayment))
        given(orderReader.getByOrderKey("ORDER-REC-1")).willReturn(order)
        given(paymentGatewayProcessor.getPGPayment("ORDER-REC-1"))
            .willReturn(PGPayment("PAY-KEY-1", "ORDER-REC-1", BigDecimal.valueOf(10000), PaymentGatewayStatus.DONE))

        scheduler.schedule()

        verify(paymentGatewayProcessor, never()).approvePayment(any())
        verify(paymentCompleter).complete(eq(order), eq(1L), any())
    }

    @Test
    @DisplayName("PENDING_PG: PG 상태가 READY/ABORTED이면 PG 취소 호출 없이 failUnapprovedPayment로 안전 종결한다")
    fun schedule_WhenPgPaymentStatusIsReadyOrAborted_ShouldFailUnapprovedPayment() {
        given(paymentRecoveryProcessor.claimPendingPayments(PaymentRecoverScheduler.LIMIT)).willReturn(listOf(pendingPayment))
        given(orderReader.getByOrderKey("ORDER-REC-1")).willReturn(order)
        given(paymentGatewayProcessor.getPGPayment("ORDER-REC-1"))
            .willReturn(PGPayment("PAY-KEY-1", "ORDER-REC-1", BigDecimal.valueOf(10000), PaymentGatewayStatus.READY))

        scheduler.schedule()

        verify(paymentRecoveryProcessor).failUnapprovedPayment(eq(order), eq(pendingPayment), eq("PG_READY"), any())
        verify(cancelService, never()).cancel(any())
    }

    @Test
    @DisplayName("PENDING_PG: PG 상태가 WAITING_FOR_DEPOSIT이고 만료 전이면 실패 처리하지 않고 대기한다")
    fun schedule_WhenPgStatusIsWaitingForDepositAndNotExpired_ShouldWait() {
        given(paymentRecoveryProcessor.claimPendingPayments(PaymentRecoverScheduler.LIMIT)).willReturn(listOf(pendingPayment))
        given(orderReader.getByOrderKey("ORDER-REC-1")).willReturn(order)
        given(paymentGatewayProcessor.getPGPayment("ORDER-REC-1"))
            .willReturn(PGPayment("PAY-KEY-1", "ORDER-REC-1", BigDecimal.valueOf(10000), PaymentGatewayStatus.WAITING_FOR_DEPOSIT))

        scheduler.schedule()

        verify(paymentRecoveryProcessor, never()).failUnapprovedPayment(any(), any(), any(), any())
        verify(paymentCompleter, never()).complete(any(), any(), any())
        verify(cancelService, never()).cancel(any())
    }

    @Test
    @DisplayName("PENDING_PG: 30분 만료 상태에서 PG 조회가 실패하면 handleExpireFail(MANUAL_REVIEW)을 호출한다")
    fun schedule_WhenExpiredAndPgInquiryThrows_ShouldCallHandleExpireFail() {
        val expiredPayment = Payment(
            id = 2L,
            principal = Principal.user("U1"),
            orderKey = "ORDER-EXPIRED",
            originalAmount = BigDecimal.valueOf(10000),
            issuedCouponId = null,
            couponDiscount = BigDecimal.ZERO,
            amount = BigDecimal.valueOf(10000),
            state = PaymentState.PENDING_PG,
            externalPaymentKey = "PAY-KEY-2",
            method = PaymentMethod.CARD,
            paidAt = null,
            approveCode = null,
            createdAt = LocalDateTime.now().minusMinutes(40),
            retryCount = 0,
        )

        given(paymentRecoveryProcessor.claimPendingPayments(PaymentRecoverScheduler.LIMIT)).willReturn(listOf(expiredPayment))
        given(orderReader.getByOrderKey("ORDER-EXPIRED")).willReturn(order)
        given(paymentGatewayProcessor.getPGPayment("ORDER-EXPIRED")).willThrow(RuntimeException("PG timeout"))

        scheduler.schedule()

        verify(paymentRecoveryProcessor).handleExpireFail(expiredPayment)
    }

    @Test
    @DisplayName("PENDING_PG: 미만료 상태에서 PG 조회 예외 발생 시 handleRetry를 호출한다")
    fun schedule_WhenExceptionOccurs_ShouldCallHandleRetry() {
        given(paymentRecoveryProcessor.claimPendingPayments(PaymentRecoverScheduler.LIMIT)).willReturn(listOf(pendingPayment))
        given(orderReader.getByOrderKey("ORDER-REC-1")).willReturn(order)
        given(paymentGatewayProcessor.getPGPayment("ORDER-REC-1"))
            .willThrow(RuntimeException("PG Connection Failed"))

        scheduler.schedule()

        verify(paymentRecoveryProcessor).handleRetry(eq(pendingPayment), eq(5))
        verify(cancelService, never()).cancel(any())
    }

    @Test
    @DisplayName("CANCEL_PENDING: PG가 이미 CANCELED이면 PG 재호출 없이 completeCancelTx로 Dual Write를 자동 복구한다")
    fun schedule_WhenCancelPendingAndPgCanceled_ShouldCompleteCancelTx() {
        val cancelPendingPayment = Payment(
            id = 3L,
            principal = Principal.user("U1"),
            orderKey = "ORDER-REC-1",
            originalAmount = BigDecimal.valueOf(10000),
            issuedCouponId = null,
            couponDiscount = BigDecimal.ZERO,
            amount = BigDecimal.valueOf(10000),
            state = PaymentState.CANCEL_PENDING,
            externalPaymentKey = "PAY-KEY-3",
            method = PaymentMethod.CARD,
            paidAt = LocalDateTime.now().minusMinutes(10),
            approveCode = "APPR-1",
            createdAt = LocalDateTime.now().minusMinutes(10),
            retryCount = 0,
        )
        given(paymentRecoveryProcessor.claimPendingPayments(PaymentRecoverScheduler.LIMIT)).willReturn(listOf(cancelPendingPayment))
        given(orderReader.getByOrderKey("ORDER-REC-1")).willReturn(order)
        given(paymentGatewayProcessor.getPGPayment("ORDER-REC-1")).willReturn(
            PGPayment(
                paymentKey = "PAY-KEY-3",
                orderKey = "ORDER-REC-1",
                amount = BigDecimal.valueOf(10000),
                status = PaymentGatewayStatus.CANCELED,
                lastCancelTransactionKey = "TX-CANCEL-999",
            ),
        )

        scheduler.schedule()

        verify(cancelTxHandler).completeCancelTx(
            eq(order),
            eq(cancelPendingPayment),
            any<CancelEvent>(),
            eq("TX-CANCEL-999"),
            any(),
        )
        verify(cancelService, never()).cancel(any())
    }

    @Test
    @DisplayName("CANCEL_PENDING: PG가 아직 DONE이면 cancelService.cancel로 취소를 재시도한다")
    fun schedule_WhenCancelPendingAndPgDone_ShouldRetryCancelService() {
        val cancelPendingPayment = Payment(
            id = 4L,
            principal = Principal.user("U1"),
            orderKey = "ORDER-REC-1",
            originalAmount = BigDecimal.valueOf(10000),
            issuedCouponId = null,
            couponDiscount = BigDecimal.ZERO,
            amount = BigDecimal.valueOf(10000),
            state = PaymentState.CANCEL_PENDING,
            externalPaymentKey = "PAY-KEY-4",
            method = PaymentMethod.CARD,
            paidAt = LocalDateTime.now().minusMinutes(10),
            approveCode = "APPR-1",
            createdAt = LocalDateTime.now().minusMinutes(10),
            retryCount = 0,
        )
        given(paymentRecoveryProcessor.claimPendingPayments(PaymentRecoverScheduler.LIMIT)).willReturn(listOf(cancelPendingPayment))
        given(orderReader.getByOrderKey("ORDER-REC-1")).willReturn(order)
        given(paymentGatewayProcessor.getPGPayment("ORDER-REC-1"))
            .willReturn(PGPayment("PAY-KEY-4", "ORDER-REC-1", BigDecimal.valueOf(10000), PaymentGatewayStatus.DONE))

        scheduler.schedule()

        verify(cancelService).cancel(order)
    }
}
