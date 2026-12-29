package com.coffee.gu.reconciliation

import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.LocalDateTime

@Component
class PaymentReconciliationScheduler(
    private val paymentReconciliationProcessor: PaymentReconciliationProcessor,
) {
    companion object {
        private val log = LoggerFactory.getLogger(PaymentReconciliationScheduler::class.java)
        private const val LOOKBACK_HOURS = 2L
    }

    @Scheduled(cron = "0 0 * * * *")
    fun runHourlyReconciliation() {
        val to = LocalDateTime.now()
        val from = to.minusHours(LOOKBACK_HOURS)
        val summary = paymentReconciliationProcessor.reconcile(from, to)
        log.info(
            "정기 결제 대사 완료 ({} ~ {}): total={}, matched={}, autoRecovered={}, manualReview={}",
            from,
            to,
            summary.totalChecked,
            summary.matchedCount,
            summary.autoRecoveredCount,
            summary.manualReviewCount,
        )
    }
}
