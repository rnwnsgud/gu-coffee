package com.coffee.gu.api.controller.admin.response

import com.coffee.gu.enums.PaymentState
import com.coffee.gu.enums.ReconciliationResolution
import com.coffee.gu.enums.ReconciliationStatus
import com.coffee.gu.reconciliation.PaymentReconciliation
import com.coffee.gu.reconciliation.PaymentReconciliationSummary
import java.math.BigDecimal
import java.time.LocalDateTime

data class ReconciliationResponse(
    val id: Long,
    val orderKey: String,
    val paymentId: Long,
    val externalPaymentKey: String?,
    val internalState: PaymentState,
    val pgState: String?,
    val internalAmount: BigDecimal,
    val pgAmount: BigDecimal?,
    val status: ReconciliationStatus,
    val resolution: ReconciliationResolution,
    val detail: String?,
    val reconciledAt: LocalDateTime,
    val resolvedAt: LocalDateTime?,
) {
    companion object {
        fun from(reconciliation: PaymentReconciliation): ReconciliationResponse {
            return ReconciliationResponse(
                id = reconciliation.id,
                orderKey = reconciliation.orderKey,
                paymentId = reconciliation.paymentId,
                externalPaymentKey = reconciliation.externalPaymentKey,
                internalState = reconciliation.internalState,
                pgState = reconciliation.pgState,
                internalAmount = reconciliation.internalAmount,
                pgAmount = reconciliation.pgAmount,
                status = reconciliation.status,
                resolution = reconciliation.resolution,
                detail = reconciliation.detail,
                reconciledAt = reconciliation.reconciledAt,
                resolvedAt = reconciliation.resolvedAt,
            )
        }
    }
}

data class ReconciliationSummaryResponse(
    val totalChecked: Int,
    val matchedCount: Int,
    val autoRecoveredCount: Int,
    val manualReviewCount: Int,
    val discrepancies: List<ReconciliationResponse>,
) {
    companion object {
        fun from(summary: PaymentReconciliationSummary): ReconciliationSummaryResponse {
            return ReconciliationSummaryResponse(
                totalChecked = summary.totalChecked,
                matchedCount = summary.matchedCount,
                autoRecoveredCount = summary.autoRecoveredCount,
                manualReviewCount = summary.manualReviewCount,
                discrepancies = summary.discrepancies.map { ReconciliationResponse.from(it) },
            )
        }
    }
}
