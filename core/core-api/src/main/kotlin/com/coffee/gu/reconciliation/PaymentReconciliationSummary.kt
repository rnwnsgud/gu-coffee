package com.coffee.gu.reconciliation

data class PaymentReconciliationSummary(
    val totalChecked: Int,
    val matchedCount: Int,
    val autoRecoveredCount: Int,
    val manualReviewCount: Int,
    val discrepancies: List<PaymentReconciliation>,
)
