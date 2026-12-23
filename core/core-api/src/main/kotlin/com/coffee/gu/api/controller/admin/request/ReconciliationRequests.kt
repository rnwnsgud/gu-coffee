package com.coffee.gu.api.controller.admin.request

import java.time.LocalDateTime

data class RunReconciliationRequest(
    val from: LocalDateTime,
    val to: LocalDateTime,
)

data class ResolveReconciliationRequest(
    val detail: String? = null,
)
