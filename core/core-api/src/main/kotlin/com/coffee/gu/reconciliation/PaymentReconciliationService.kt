package com.coffee.gu.reconciliation

import com.coffee.gu.enums.ReconciliationResolution
import org.springframework.stereotype.Service
import java.time.LocalDateTime

@Service
class PaymentReconciliationService(
    private val paymentReconciliationProcessor: PaymentReconciliationProcessor,
    private val paymentReconciliationManager: PaymentReconciliationManager,
) {
    fun runReconciliation(from: LocalDateTime, to: LocalDateTime): PaymentReconciliationSummary {
        return paymentReconciliationProcessor.reconcile(from, to)
    }

    fun getByResolution(resolution: ReconciliationResolution, limit: Int): List<PaymentReconciliation> {
        return paymentReconciliationManager.findByResolution(resolution, limit)
    }

    fun resolveManualReview(reconciliationId: Long, detail: String?): PaymentReconciliation {
        return paymentReconciliationManager.resolve(reconciliationId, detail)
    }
}
