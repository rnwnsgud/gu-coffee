package com.coffee.gu.reconciliation

import com.coffee.gu.CancelEvent
import com.coffee.gu.PGPayment
import com.coffee.gu.PaymentGatewayNonRetryableException
import com.coffee.gu.PaymentGatewayStatus
import com.coffee.gu.Principal
import com.coffee.gu.cancel.CancelTxHandler
import com.coffee.gu.enums.OrderState
import com.coffee.gu.enums.PaymentMethod
import com.coffee.gu.enums.PaymentState
import com.coffee.gu.enums.ReconciliationResolution
import com.coffee.gu.enums.ReconciliationStatus
import com.coffee.gu.order.Order
import com.coffee.gu.order.OrderReader
import com.coffee.gu.payment.Payment
import com.coffee.gu.payment.PaymentCompleter
import com.coffee.gu.payment.PaymentGatewayProcessor
import com.coffee.gu.payment.PaymentManager
import com.coffee.gu.payment.PaymentReader
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import java.math.BigDecimal
import java.time.LocalDateTime

class PaymentReconciliationProcessorTest {

    private val paymentReader: PaymentReader = mock()
    private val paymentManager: PaymentManager = mock()
    private val orderReader: OrderReader = mock()
    private val paymentGatewayProcessor: PaymentGatewayProcessor = mock()
    private val paymentCompleter: PaymentCompleter = mock()
    private val cancelTxHandler: CancelTxHandler = mock()
    private val paymentReconciliationManager: PaymentReconciliationManager = mock()

    private lateinit var processor: PaymentReconciliationProcessor

    @BeforeEach
    fun setUp() {
        processor = PaymentReconciliationProcessor(
            paymentReader = paymentReader,
            paymentManager = paymentManager,
            orderReader = orderReader,
            paymentGatewayProcessor = paymentGatewayProcessor,
            paymentCompleter = paymentCompleter,
            cancelTxHandler = cancelTxHandler,
            paymentReconciliationManager = paymentReconciliationManager,
        )
        given(paymentReconciliationManager.save(any())).willAnswer { it.arguments[0] as PaymentReconciliation }
    }

    @Test
    @DisplayName("금액 불일치(AMOUNT_MISMATCH)는 절대 자동 복구하지 않고 MANUAL_REVIEW_REQUIRED로 격리한다")
    fun reconcile_WhenAmountMismatch_ShouldRequireManualReview() {
        val from = LocalDateTime.now().minusHours(2)
        val to = LocalDateTime.now()
        val payment = createPayment(orderKey = "ORD-AMT", state = PaymentState.SUCCESS, amount = BigDecimal("5000.00"))
        given(paymentReader.findByUpdatedAtBetween(from, to)).willReturn(listOf(payment))
        given(paymentGatewayProcessor.getPGPayment("ORD-AMT")).willReturn(
            PGPayment("PAY-AMT", "ORD-AMT", BigDecimal("4500.00"), PaymentGatewayStatus.DONE),
        )

        val summary = processor.reconcile(from, to)

        assertThat(summary.totalChecked).isEqualTo(1)
        assertThat(summary.manualReviewCount).isEqualTo(1)
        assertThat(summary.autoRecoveredCount).isEqualTo(0)
        assertThat(summary.discrepancies.first().status).isEqualTo(ReconciliationStatus.AMOUNT_MISMATCH)
        assertThat(summary.discrepancies.first().resolution).isEqualTo(ReconciliationResolution.MANUAL_REVIEW_REQUIRED)
        assertThat(payment.state).isEqualTo(PaymentState.MANUAL_REVIEW)
        verify(paymentCompleter, never()).complete(any(), any(), any())
    }

    @Test
    @DisplayName("내부 UNKNOWN/PENDING_PG이고 PG가 DONE(금액 일치)이면 자동 승인 복구(AUTO_RECOVERED)한다")
    fun reconcile_WhenUnknownAndPgDoneWithSameAmount_ShouldAutoRecoverComplete() {
        val from = LocalDateTime.now().minusHours(2)
        val to = LocalDateTime.now()
        val payment = createPayment(orderKey = "ORD-UNK", state = PaymentState.UNKNOWN, amount = BigDecimal("5000.00"))
        val order = createOrder("ORD-UNK", OrderState.CREATED)
        given(paymentReader.findByUpdatedAtBetween(from, to)).willReturn(listOf(payment))
        given(orderReader.getByOrderKey("ORD-UNK")).willReturn(order)
        given(paymentGatewayProcessor.getPGPayment("ORD-UNK")).willReturn(
            PGPayment("PAY-UNK", "ORD-UNK", BigDecimal("5000.00"), PaymentGatewayStatus.DONE),
        )

        val summary = processor.reconcile(from, to)

        assertThat(summary.autoRecoveredCount).isEqualTo(1)
        assertThat(summary.manualReviewCount).isEqualTo(0)
        verify(paymentCompleter).complete(eq(order), eq(payment.id), any())
    }

    @Test
    @DisplayName("내부 SUCCESS/CANCEL_PENDING이고 PG가 CANCELED이면 내부 취소를 자동 동기화(AUTO_RECOVERED)한다")
    fun reconcile_WhenCancelPendingAndPgCanceled_ShouldAutoRecoverCancel() {
        val from = LocalDateTime.now().minusHours(2)
        val to = LocalDateTime.now()
        val payment = createPayment(orderKey = "ORD-CAN", state = PaymentState.CANCEL_PENDING, amount = BigDecimal("5000.00"))
        val order = createOrder("ORD-CAN", OrderState.PAID)
        given(paymentReader.findByUpdatedAtBetween(from, to)).willReturn(listOf(payment))
        given(orderReader.getByOrderKey("ORD-CAN")).willReturn(order)
        given(paymentGatewayProcessor.getPGPayment("ORD-CAN")).willReturn(
            PGPayment(
                paymentKey = "PAY-CAN",
                orderKey = "ORD-CAN",
                amount = BigDecimal("5000.00"),
                status = PaymentGatewayStatus.CANCELED,
                lastCancelTransactionKey = "CANCEL-TX-123",
            ),
        )

        val summary = processor.reconcile(from, to)

        assertThat(summary.autoRecoveredCount).isEqualTo(1)
        verify(cancelTxHandler).completeCancelTx(
            eq(order),
            eq(payment),
            any<CancelEvent>(),
            eq("CANCEL-TX-123"),
            any(),
        )
    }

    @Test
    @DisplayName("내부 FAILED인데 PG가 DONE인 유령 과금 위험 건은 자동 복구하지 않고 MANUAL_REVIEW_REQUIRED로 격리한다")
    fun reconcile_WhenFailedInternalAndPgDone_ShouldRequireManualReview() {
        val from = LocalDateTime.now().minusHours(2)
        val to = LocalDateTime.now()
        val payment = createPayment(orderKey = "ORD-GHOST", state = PaymentState.FAILED, amount = BigDecimal("5000.00"))
        given(paymentReader.findByUpdatedAtBetween(from, to)).willReturn(listOf(payment))
        given(paymentGatewayProcessor.getPGPayment("ORD-GHOST")).willReturn(
            PGPayment("PAY-GHOST", "ORD-GHOST", BigDecimal("5000.00"), PaymentGatewayStatus.DONE),
        )

        val summary = processor.reconcile(from, to)

        assertThat(summary.manualReviewCount).isEqualTo(1)
        assertThat(payment.state).isEqualTo(PaymentState.MANUAL_REVIEW)
        verify(paymentCompleter, never()).complete(any(), any(), any())
    }

    @Test
    @DisplayName("내부 SUCCESS인데 PG에서 404(PG_MISSING)이면 MANUAL_REVIEW_REQUIRED로 격리한다")
    fun reconcile_WhenSuccessInternalAndPgMissing_ShouldRequireManualReview() {
        val from = LocalDateTime.now().minusHours(2)
        val to = LocalDateTime.now()
        val payment = createPayment(orderKey = "ORD-MISS", state = PaymentState.SUCCESS, amount = BigDecimal("5000.00"))
        given(paymentReader.findByUpdatedAtBetween(from, to)).willReturn(listOf(payment))
        given(paymentGatewayProcessor.getPGPayment("ORD-MISS"))
            .willThrow(PaymentGatewayNonRetryableException(404, "Not Found"))

        val summary = processor.reconcile(from, to)

        assertThat(summary.manualReviewCount).isEqualTo(1)
        assertThat(summary.discrepancies.first().status).isEqualTo(ReconciliationStatus.PG_MISSING)
        assertThat(payment.state).isEqualTo(PaymentState.MANUAL_REVIEW)
    }

    private fun createPayment(orderKey: String, state: PaymentState, amount: BigDecimal): Payment {
        return Payment(
            id = 1L,
            principal = Principal.user("U1"),
            orderKey = orderKey,
            originalAmount = amount,
            issuedCouponId = null,
            couponDiscount = null,
            amount = amount,
            state = state,
            externalPaymentKey = "PAY-$orderKey",
            method = PaymentMethod.CARD,
            paidAt = LocalDateTime.now(),
            approveCode = "APPR-1",
        )
    }

    private fun createOrder(orderKey: String, state: OrderState): Order {
        return Order(
            key = orderKey,
            name = "아메리카노",
            principal = Principal.user("U1"),
            storeId = 1L,
            totalPrice = BigDecimal("5000.00"),
            state = state,
            lines = emptyList(),
        )
    }
}
