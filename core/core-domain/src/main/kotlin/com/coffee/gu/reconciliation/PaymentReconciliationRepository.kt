package com.coffee.gu.reconciliation

import com.coffee.gu.enums.ReconciliationResolution

interface PaymentReconciliationRepository {
    fun save(reconciliation: PaymentReconciliation): PaymentReconciliation
    fun findById(id: Long): PaymentReconciliation?
    fun findByResolution(resolution: ReconciliationResolution, limit: Int): List<PaymentReconciliation>
}
