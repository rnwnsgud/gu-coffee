package com.coffee.gu.reconciliation

import com.coffee.gu.enums.ReconciliationResolution
import com.coffee.gu.reconciliation.QPaymentReconciliationEntity.paymentReconciliationEntity
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class PaymentReconciliationRepositoryImpl(
    private val paymentReconciliationJpaRepository: PaymentReconciliationJpaRepository,
    private val jpaQueryFactory: JPAQueryFactory,
) : PaymentReconciliationRepository {

    override fun save(reconciliation: PaymentReconciliation): PaymentReconciliation {
        val saved = paymentReconciliationJpaRepository.save(PaymentReconciliationEntity.from(reconciliation))
        return saved.toModel()
    }

    override fun findById(id: Long): PaymentReconciliation? {
        return paymentReconciliationJpaRepository.findByIdOrNull(id)?.toModel()
    }

    override fun findByResolution(resolution: ReconciliationResolution, limit: Int): List<PaymentReconciliation> {
        return jpaQueryFactory
            .selectFrom(paymentReconciliationEntity)
            .where(paymentReconciliationEntity.resolution.eq(resolution))
            .orderBy(paymentReconciliationEntity.reconciledAt.desc())
            .limit(limit.toLong())
            .fetch()
            .map { it.toModel() }
    }
}
