package com.coffee.gu.support.pg

import com.coffee.gu.CancelEvent
import com.coffee.gu.PGConfirmResult
import com.coffee.gu.PaymentGatewayStatus
import com.coffee.gu.cancel.CancelService
import com.coffee.gu.cancel.CancelTxHandler
import com.coffee.gu.enums.PaymentMethod
import com.coffee.gu.enums.PaymentState
import com.coffee.gu.order.Order
import com.coffee.gu.order.OrderReader
import com.coffee.gu.payment.Payment
import com.coffee.gu.payment.PaymentCompleter
import com.coffee.gu.payment.PaymentGatewayProcessor
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.LocalDateTime

@Component
class PaymentRecoverScheduler(
    private val paymentRecoveryProcessor: PaymentRecoveryProcessor,
    private val orderReader: OrderReader,
    private val paymentGatewayProcessor: PaymentGatewayProcessor,
    private val paymentCompleter: PaymentCompleter,
    private val cancelService: CancelService,
    private val cancelTxHandler: CancelTxHandler,
) {
    companion object {
        private val log = LoggerFactory.getLogger(PaymentRecoverScheduler::class.java)
        private const val MAX_RETRY_COUNT = 5
        private val EXPIRATION_TIMEOUT: Duration = Duration.ofMinutes(30)
        const val LIMIT = 20
    }

    @Scheduled(cron = "0 * * * * *")
    fun schedule() {
        val pendingPayments = paymentRecoveryProcessor.claimPendingPayments(LIMIT)
        for (pendingPayment in pendingPayments) {
            val order = orderReader.getByOrderKey(pendingPayment.orderKey)
            when (pendingPayment.state) {
                PaymentState.CANCEL_PENDING -> recoverCancelPending(order, pendingPayment)
                PaymentState.PENDING_PG -> recoverPendingApproval(order, pendingPayment)
                else -> Unit
            }
        }
    }

    private fun recoverPendingApproval(order: Order, pendingPayment: Payment) {
        val expired = pendingPayment.isExpired(EXPIRATION_TIMEOUT)
        try {
            val pgPayment = paymentGatewayProcessor.getPGPayment(pendingPayment.orderKey)
            when (pgPayment.status) {
                PaymentGatewayStatus.DONE -> {
                    val pgConfirmResult = PGConfirmResult.success(
                        pgPayment.orderKey,
                        pgPayment.paymentKey,
                        pgPayment.method ?: pendingPayment.method ?: PaymentMethod.CARD,
                        pgPayment.approveCode ?: pendingPayment.approveCode,
                        pgPayment.approvedAt ?: pendingPayment.paidAt ?: LocalDateTime.now(),
                    )
                    paymentCompleter.complete(order, pendingPayment.id, pgConfirmResult)
                }

                PaymentGatewayStatus.IN_PROGRESS,
                PaymentGatewayStatus.WAITING_FOR_DEPOSIT,
                -> {
                    if (expired) {
                        paymentRecoveryProcessor.failUnapprovedPayment(
                            order,
                            pendingPayment,
                            "PG_EXPIRED",
                            "결제 대기 시간 초과 (${pgPayment.status.name})",
                        )
                    } else {
                        log.info(
                            "PG 중간 상태({}) 대기로 실패 처리 보류: orderKey={}",
                            pgPayment.status,
                            pendingPayment.orderKey,
                        )
                    }
                }

                PaymentGatewayStatus.READY,
                PaymentGatewayStatus.ABORTED,
                PaymentGatewayStatus.EXPIRED,
                PaymentGatewayStatus.CANCELED,
                PaymentGatewayStatus.PARTIAL_CANCELED,
                -> {
                    paymentRecoveryProcessor.failUnapprovedPayment(
                        order,
                        pendingPayment,
                        "PG_${pgPayment.status.name}",
                        "PG 미승인/취소 상태 확인으로 실패 종결",
                    )
                }
            }
        } catch (e: Exception) {
            log.warn("PENDING_PG 복구 실패: orderKey={}, expired={}", pendingPayment.orderKey, expired, e)
            if (expired) {
                paymentRecoveryProcessor.handleExpireFail(pendingPayment)
            } else {
                paymentRecoveryProcessor.handleRetry(pendingPayment, MAX_RETRY_COUNT)
            }
        }
    }

    private fun recoverCancelPending(order: Order, cancelPendingPayment: Payment) {
        try {
            val pgPayment = paymentGatewayProcessor.getPGPayment(cancelPendingPayment.orderKey)
            when (pgPayment.status) {
                PaymentGatewayStatus.CANCELED,
                PaymentGatewayStatus.PARTIAL_CANCELED,
                -> {
                    val cancelKey = pgPayment.lastCancelTransactionKey?.takeIf { it.isNotBlank() }
                        ?: pgPayment.paymentKey
                    cancelTxHandler.completeCancelTx(
                        order = order,
                        payment = cancelPendingPayment,
                        event = CancelEvent(order.key),
                        externalCancelKey = cancelKey,
                        reason = "PG 취소 동기화 자동 복구",
                    )
                }

                PaymentGatewayStatus.DONE -> {
                    cancelService.cancel(order)
                }

                PaymentGatewayStatus.READY,
                PaymentGatewayStatus.ABORTED,
                PaymentGatewayStatus.EXPIRED,
                -> {
                    paymentRecoveryProcessor.failUnapprovedPayment(
                        order,
                        cancelPendingPayment,
                        "PG_${pgPayment.status.name}",
                        "PG 미승인 확인으로 보상 취소 종료",
                    )
                }

                PaymentGatewayStatus.IN_PROGRESS,
                PaymentGatewayStatus.WAITING_FOR_DEPOSIT,
                -> {
                    log.info(
                        "CANCEL_PENDING 대상 PG 중간 상태({}) 대기로 보류: orderKey={}",
                        pgPayment.status,
                        cancelPendingPayment.orderKey,
                    )
                }
            }
        } catch (e: Exception) {
            log.warn("CANCEL_PENDING 복구 실패: orderKey={}", cancelPendingPayment.orderKey, e)
            paymentRecoveryProcessor.handleRetry(cancelPendingPayment, MAX_RETRY_COUNT)
        }
    }
}
