package com.coffee.gu.reconciliation

import com.coffee.gu.BaseEntity
import com.coffee.gu.enums.PaymentState
import com.coffee.gu.enums.ReconciliationResolution
import com.coffee.gu.enums.ReconciliationStatus
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import java.math.BigDecimal
import java.time.LocalDateTime

@Entity
@Table(
    name = "payment_reconciliation",
    indexes = [
        Index(name = "idx_reconciliation_resolution_at", columnList = "resolution, reconciled_at"),
        Index(name = "idx_reconciliation_order_key", columnList = "order_key"),
    ],
)
class PaymentReconciliationEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long = 0L,
    val orderKey: String,
    val paymentId: Long,
    val externalPaymentKey: String? = null,
    @Enumerated(EnumType.STRING)
    val internalState: PaymentState,
    val pgState: String? = null,
    val internalAmount: BigDecimal,
    val pgAmount: BigDecimal? = null,
    @Enumerated(EnumType.STRING)
    val status: ReconciliationStatus,
    @Enumerated(EnumType.STRING)
    var resolution: ReconciliationResolution,
    var detail: String? = null,
    val reconciledAt: LocalDateTime,
    var resolvedAt: LocalDateTime? = null,
) : BaseEntity() {

    fun toModel(): PaymentReconciliation {
        return PaymentReconciliation(
            id = id,
            orderKey = orderKey,
            paymentId = paymentId,
            externalPaymentKey = externalPaymentKey,
            internalState = internalState,
            pgState = pgState,
            internalAmount = internalAmount,
            pgAmount = pgAmount,
            status = status,
            resolution = resolution,
            detail = detail,
            reconciledAt = reconciledAt,
            resolvedAt = resolvedAt,
        )
    }

    companion object {
        fun from(reconciliation: PaymentReconciliation): PaymentReconciliationEntity {
            return PaymentReconciliationEntity(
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
                detail = reconciliation.detail?.take(500),
                reconciledAt = reconciliation.reconciledAt,
                resolvedAt = reconciliation.resolvedAt,
            )
        }
    }
}
