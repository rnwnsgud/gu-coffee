package com.coffee.gu.idempotency

import com.coffee.gu.enums.IdempotencyStatus

data class ApiIdempotencyRecord(
    val id: Long = 0L,
    val principalKey: String,
    val endpoint: String,
    val idempotencyKey: String,
    val requestHash: String,
    val status: IdempotencyStatus,
    val responseBody: String? = null,
) {
    val isCompleted: Boolean
        get() = status == IdempotencyStatus.COMPLETED
}
