package com.coffee.gu.reconciliation

import com.coffee.gu.CoreException
import com.coffee.gu.ErrorType
import com.coffee.gu.enums.ReconciliationResolution
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class PaymentReconciliationManager(
    private val paymentReconciliationRepository: PaymentReconciliationRepository,
) {
    fun save(reconciliation: PaymentReconciliation): PaymentReconciliation {
        return paymentReconciliationRepository.save(reconciliation)
    }

    fun findByResolution(resolution: ReconciliationResolution, limit: Int): List<PaymentReconciliation> {
        return paymentReconciliationRepository.findByResolution(resolution, limit)
    }

    @Transactional
    fun resolve(reconciliationId: Long, detail: String?): PaymentReconciliation {
        val target = paymentReconciliationRepository.findById(reconciliationId)
            ?: throw CoreException(ErrorType.NOT_FOUND_DATA, "대사 이력을 찾을 수 없습니다: $reconciliationId")
        val resolved = target.resolve(detail)
        return paymentReconciliationRepository.save(resolved)
    }
}
