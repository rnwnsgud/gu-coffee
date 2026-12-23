package com.coffee.gu.reconciliation

import com.coffee.gu.CancelEvent
import com.coffee.gu.PGConfirmResult
import com.coffee.gu.PGPayment
import com.coffee.gu.PaymentGatewayNonRetryableException
import com.coffee.gu.PaymentGatewayStatus
import com.coffee.gu.cancel.CancelTxHandler
import com.coffee.gu.enums.PaymentMethod
import com.coffee.gu.enums.PaymentState
import com.coffee.gu.enums.ReconciliationResolution
import com.coffee.gu.enums.ReconciliationStatus
import com.coffee.gu.order.OrderReader
import com.coffee.gu.payment.Payment
import com.coffee.gu.payment.PaymentCompleter
import com.coffee.gu.payment.PaymentGatewayProcessor
import com.coffee.gu.payment.PaymentManager
import com.coffee.gu.payment.PaymentReader
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.LocalDateTime

@Component
class PaymentReconciliationProcessor(
    private val paymentReader: PaymentReader,
    private val paymentManager: PaymentManager,
    private val orderReader: OrderReader,
    private val paymentGatewayProcessor: PaymentGatewayProcessor,
    private val paymentCompleter: PaymentCompleter,
    private val cancelTxHandler: CancelTxHandler,
    private val paymentReconciliationManager: PaymentReconciliationManager,
) {
    companion object {
        private val log = LoggerFactory.getLogger(PaymentReconciliationProcessor::class.java)
    }

    fun reconcile(from: LocalDateTime, to: LocalDateTime): PaymentReconciliationSummary {
        val payments = paymentReader.findByUpdatedAtBetween(from, to)
        var matchedCount = 0
        var autoRecoveredCount = 0
        var manualReviewCount = 0
        val discrepancies = mutableListOf<PaymentReconciliation>()

        for (payment in payments) {
            val result = reconcileSingle(payment)
            when (result.resolution) {
                ReconciliationResolution.NONE -> matchedCount++
                ReconciliationResolution.AUTO_RECOVERED -> {
                    autoRecoveredCount++
                    discrepancies.add(paymentReconciliationManager.save(result))
                }
                ReconciliationResolution.MANUAL_REVIEW_REQUIRED -> {
                    manualReviewCount++
                    discrepancies.add(paymentReconciliationManager.save(result))
                }
                ReconciliationResolution.MANUALLY_RESOLVED -> matchedCount++
            }
        }

        return PaymentReconciliationSummary(
            totalChecked = payments.size,
            matchedCount = matchedCount,
            autoRecoveredCount = autoRecoveredCount,
            manualReviewCount = manualReviewCount,
            discrepancies = discrepancies,
        )
    }

    private fun reconcileSingle(payment: Payment): PaymentReconciliation {
        val now = LocalDateTime.now()
        val pgPayment = try {
            paymentGatewayProcessor.getPGPayment(payment.orderKey)
        } catch (e: PaymentGatewayNonRetryableException) {
            if (e.statusCode == 404 && payment.state == PaymentState.FAILED) {
                return matched(payment, null, now, "PG 미생성 실패 건 정합")
            }
            if (payment.state == PaymentState.SUCCESS || payment.state == PaymentState.UNKNOWN) {
                markPaymentManualReview(payment)
            }
            return manualReview(
                payment = payment,
                pgPayment = null,
                status = if (e.statusCode == 404) ReconciliationStatus.PG_MISSING else ReconciliationStatus.PG_INQUIRY_FAILED,
                detail = "PG 조회 비재시도 오류(status=${e.statusCode}): ${e.message}",
                now = now,
            )
        } catch (e: Exception) {
            log.warn("결제 대사 중 PG 조회 실패: orderKey={}", payment.orderKey, e)
            return manualReview(
                payment = payment,
                pgPayment = null,
                status = ReconciliationStatus.PG_INQUIRY_FAILED,
                detail = "PG 조회 통신 오류: ${e.message}",
                now = now,
            )
        }

        if (pgPayment.status == PaymentGatewayStatus.DONE && pgPayment.amount.compareTo(payment.amount) != 0) {
            markPaymentManualReview(payment)
            return manualReview(
                payment = payment,
                pgPayment = pgPayment,
                status = ReconciliationStatus.AMOUNT_MISMATCH,
                detail = "결제 금액 불일치 (내부=${payment.amount}, PG=${pgPayment.amount}) - 자동 복구 금지",
                now = now,
            )
        }

        return when (payment.state) {
            PaymentState.SUCCESS -> evaluateInternalSuccess(payment, pgPayment, now)
            PaymentState.CANCELED -> evaluateInternalCanceled(payment, pgPayment, now)
            PaymentState.FAILED -> evaluateInternalFailed(payment, pgPayment, now)
            PaymentState.PENDING_PG, PaymentState.UNKNOWN -> evaluateInternalPendingOrUnknown(payment, pgPayment, now)
            PaymentState.CANCEL_PENDING -> evaluateInternalCancelPending(payment, pgPayment, now)
            PaymentState.MANUAL_REVIEW -> manualReview(
                payment = payment,
                pgPayment = pgPayment,
                status = ReconciliationStatus.STATE_MISMATCH,
                detail = "이미 수동 검수(MANUAL_REVIEW) 대기 중 (PG=${pgPayment.status})",
                now = now,
            )
            PaymentState.READY -> matched(payment, pgPayment, now, "READY 상태 스킵")
        }
    }

    private fun evaluateInternalSuccess(payment: Payment, pgPayment: PGPayment, now: LocalDateTime): PaymentReconciliation {
        return when (pgPayment.status) {
            PaymentGatewayStatus.DONE -> matched(payment, pgPayment, now, "승인 정합")
            PaymentGatewayStatus.CANCELED, PaymentGatewayStatus.PARTIAL_CANCELED -> {
                autoRecoverCancel(payment, pgPayment, now, "PG 취소 완료 감지 -> 내부 취소 자동 동기화")
            }
            else -> {
                markPaymentManualReview(payment)
                manualReview(
                    payment = payment,
                    pgPayment = pgPayment,
                    status = ReconciliationStatus.STATE_MISMATCH,
                    detail = "내부는 SUCCESS이나 PG 상태가 ${pgPayment.status}로 불일치",
                    now = now,
                )
            }
        }
    }

    private fun evaluateInternalCanceled(payment: Payment, pgPayment: PGPayment, now: LocalDateTime): PaymentReconciliation {
        return when (pgPayment.status) {
            PaymentGatewayStatus.CANCELED, PaymentGatewayStatus.PARTIAL_CANCELED ->
                matched(payment, pgPayment, now, "취소 정합")
            PaymentGatewayStatus.DONE -> {
                markPaymentManualReview(payment)
                manualReview(
                    payment = payment,
                    pgPayment = pgPayment,
                    status = ReconciliationStatus.STATE_MISMATCH,
                    detail = "내부는 CANCELED이나 PG는 DONE(유령 과금 위험) - 수동 환불 검수 필요",
                    now = now,
                )
            }
            else -> matched(payment, pgPayment, now, "취소/미승인 정합 (PG=${pgPayment.status})")
        }
    }

    private fun evaluateInternalFailed(payment: Payment, pgPayment: PGPayment, now: LocalDateTime): PaymentReconciliation {
        return when (pgPayment.status) {
            PaymentGatewayStatus.DONE -> {
                markPaymentManualReview(payment)
                manualReview(
                    payment = payment,
                    pgPayment = pgPayment,
                    status = ReconciliationStatus.STATE_MISMATCH,
                    detail = "내부는 FAILED이나 PG는 DONE(미반영 과금 위험) - 수동 검수 필요",
                    now = now,
                )
            }
            else -> matched(payment, pgPayment, now, "실패 정합 (PG=${pgPayment.status})")
        }
    }

    private fun evaluateInternalPendingOrUnknown(
        payment: Payment,
        pgPayment: PGPayment,
        now: LocalDateTime,
    ): PaymentReconciliation {
        return when (pgPayment.status) {
            PaymentGatewayStatus.DONE -> autoRecoverComplete(payment, pgPayment, now)
            PaymentGatewayStatus.IN_PROGRESS, PaymentGatewayStatus.WAITING_FOR_DEPOSIT ->
                matched(payment, pgPayment, now, "PG 중간 상태(${pgPayment.status}) 대기 중")
            else -> manualReview(
                payment = payment,
                pgPayment = pgPayment,
                status = ReconciliationStatus.STATE_MISMATCH,
                detail = "내부 ${payment.state} 상태와 PG ${pgPayment.status} 불일치",
                now = now,
            )
        }
    }

    private fun evaluateInternalCancelPending(
        payment: Payment,
        pgPayment: PGPayment,
        now: LocalDateTime,
    ): PaymentReconciliation {
        return when (pgPayment.status) {
            PaymentGatewayStatus.CANCELED, PaymentGatewayStatus.PARTIAL_CANCELED ->
                autoRecoverCancel(payment, pgPayment, now, "CANCEL_PENDING 건 PG 취소 확인 -> 내부 취소 자동 완료")
            else -> manualReview(
                payment = payment,
                pgPayment = pgPayment,
                status = ReconciliationStatus.STATE_MISMATCH,
                detail = "CANCEL_PENDING 건의 PG 상태가 ${pgPayment.status}로 미종결",
                now = now,
            )
        }
    }

    private fun autoRecoverComplete(payment: Payment, pgPayment: PGPayment, now: LocalDateTime): PaymentReconciliation {
        return try {
            val order = orderReader.getByOrderKey(payment.orderKey)
            val confirmResult = PGConfirmResult.success(
                orderId = pgPayment.orderKey,
                paymentKey = pgPayment.paymentKey,
                paymentMethod = pgPayment.method ?: payment.method ?: PaymentMethod.CARD,
                approveCode = pgPayment.approveCode ?: payment.approveCode,
                approvedAt = pgPayment.approvedAt ?: payment.paidAt ?: now,
            )
            paymentCompleter.complete(order, payment.id, confirmResult)
            PaymentReconciliation(
                orderKey = payment.orderKey,
                paymentId = payment.id,
                externalPaymentKey = pgPayment.paymentKey,
                internalState = payment.state,
                pgState = pgPayment.status.name,
                internalAmount = payment.amount,
                pgAmount = pgPayment.amount,
                status = ReconciliationStatus.STATE_MISMATCH,
                resolution = ReconciliationResolution.AUTO_RECOVERED,
                detail = "PG DONE 확인 -> 내부 결제 완료 자동 복구",
                reconciledAt = now,
                resolvedAt = now,
            )
        } catch (e: Exception) {
            markPaymentManualReview(payment)
            manualReview(
                payment = payment,
                pgPayment = pgPayment,
                status = ReconciliationStatus.STATE_MISMATCH,
                detail = "PG DONE 자동 복구 실패: ${e.message}",
                now = now,
            )
        }
    }

    private fun autoRecoverCancel(
        payment: Payment,
        pgPayment: PGPayment,
        now: LocalDateTime,
        detail: String,
    ): PaymentReconciliation {
        return try {
            val order = orderReader.getByOrderKey(payment.orderKey)
            val cancelKey = pgPayment.lastCancelTransactionKey?.takeIf { it.isNotBlank() } ?: pgPayment.paymentKey
            cancelTxHandler.completeCancelTx(
                order = order,
                payment = payment,
                event = CancelEvent(order.key),
                externalCancelKey = cancelKey,
                reason = detail,
            )
            PaymentReconciliation(
                orderKey = payment.orderKey,
                paymentId = payment.id,
                externalPaymentKey = pgPayment.paymentKey,
                internalState = payment.state,
                pgState = pgPayment.status.name,
                internalAmount = payment.amount,
                pgAmount = pgPayment.amount,
                status = ReconciliationStatus.STATE_MISMATCH,
                resolution = ReconciliationResolution.AUTO_RECOVERED,
                detail = detail,
                reconciledAt = now,
                resolvedAt = now,
            )
        } catch (e: Exception) {
            markPaymentManualReview(payment)
            manualReview(
                payment = payment,
                pgPayment = pgPayment,
                status = ReconciliationStatus.STATE_MISMATCH,
                detail = "PG 취소 자동 복구 실패: ${e.message}",
                now = now,
            )
        }
    }

    private fun markPaymentManualReview(payment: Payment) {
        if (!payment.isManualReview) {
            payment.markManualReview()
            paymentManager.save(payment)
        }
    }

    private fun matched(payment: Payment, pgPayment: PGPayment?, now: LocalDateTime, detail: String): PaymentReconciliation {
        return PaymentReconciliation(
            orderKey = payment.orderKey,
            paymentId = payment.id,
            externalPaymentKey = pgPayment?.paymentKey ?: payment.externalPaymentKey,
            internalState = payment.state,
            pgState = pgPayment?.status?.name,
            internalAmount = payment.amount,
            pgAmount = pgPayment?.amount,
            status = ReconciliationStatus.MATCHED,
            resolution = ReconciliationResolution.NONE,
            detail = detail,
            reconciledAt = now,
        )
    }

    private fun manualReview(
        payment: Payment,
        pgPayment: PGPayment?,
        status: ReconciliationStatus,
        detail: String,
        now: LocalDateTime,
    ): PaymentReconciliation {
        return PaymentReconciliation(
            orderKey = payment.orderKey,
            paymentId = payment.id,
            externalPaymentKey = pgPayment?.paymentKey ?: payment.externalPaymentKey,
            internalState = payment.state,
            pgState = pgPayment?.status?.name,
            internalAmount = payment.amount,
            pgAmount = pgPayment?.amount,
            status = status,
            resolution = ReconciliationResolution.MANUAL_REVIEW_REQUIRED,
            detail = detail,
            reconciledAt = now,
        )
    }
}
