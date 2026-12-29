package com.coffee.gu

import java.math.BigDecimal
import java.time.LocalDateTime

data class PGCancelResult(
    val transactionKey: String? = null,
    val canceledAmount: BigDecimal? = null,
    val cancelReason: String? = null,
    val canceledAt: LocalDateTime? = null,
)
