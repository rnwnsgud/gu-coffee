package com.coffee.gu.reconciliation

import com.coffee.gu.enums.PaymentState
import com.coffee.gu.enums.ReconciliationResolution
import com.coffee.gu.enums.ReconciliationStatus
import java.math.BigDecimal
import java.time.LocalDateTime

data class PaymentReconciliation(
    val id: Long = 0L,
    val orderKey: String,
    val paymentId: Long,
    val externalPaymentKey: String? = null,
    val internalState: PaymentState,
    val pgState: String? = null,
    val internalAmount: BigDecimal,
    val pgAmount: BigDecimal? = null,
    val status: ReconciliationStatus,
    val resolution: ReconciliationResolution,
    val detail: String? = null,
    val reconciledAt: LocalDateTime = LocalDateTime.now(),
    val resolvedAt: LocalDateTime? = null,
) {
    fun resolve(detail: String?, now: LocalDateTime = LocalDateTime.now()): PaymentReconciliation {
        return copy(
            resolution = ReconciliationResolution.MANUALLY_RESOLVED,
            detail = detail ?: this.detail,
            resolvedAt = now,
        )
    }
}
