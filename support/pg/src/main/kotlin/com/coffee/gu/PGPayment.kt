package com.coffee.gu

import com.coffee.gu.enums.PaymentMethod
import java.math.BigDecimal
import java.time.LocalDateTime

data class PGPayment(
    val paymentKey: String,
    val orderKey: String,
    val amount: BigDecimal,
    val status: PaymentGatewayStatus,
    val method: PaymentMethod? = null,
    val approveCode: String? = null,
    val approvedAt: LocalDateTime? = null,
    val lastCancelTransactionKey: String? = null,
    val canceledAmount: BigDecimal? = null,
)
