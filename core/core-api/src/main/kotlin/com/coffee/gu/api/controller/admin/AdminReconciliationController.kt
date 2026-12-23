package com.coffee.gu.api.controller.admin

import com.coffee.gu.api.controller.admin.request.ResolveReconciliationRequest
import com.coffee.gu.api.controller.admin.request.RunReconciliationRequest
import com.coffee.gu.api.controller.admin.response.ReconciliationResponse
import com.coffee.gu.api.controller.admin.response.ReconciliationSummaryResponse
import com.coffee.gu.enums.ReconciliationResolution
import com.coffee.gu.reconciliation.PaymentReconciliationService
import com.coffee.gu.response.ApiResponse
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/admin/v1/reconciliation")
class AdminReconciliationController(
    private val paymentReconciliationService: PaymentReconciliationService,
) {
    @PostMapping("/run")
    fun runReconciliation(
        @RequestBody request: RunReconciliationRequest,
    ): ApiResponse<ReconciliationSummaryResponse> {
        val summary = paymentReconciliationService.runReconciliation(request.from, request.to)
        return ApiResponse.success(ReconciliationSummaryResponse.from(summary))
    }

    @GetMapping
    fun getReconciliations(
        @RequestParam(defaultValue = "MANUAL_REVIEW_REQUIRED") resolution: ReconciliationResolution,
        @RequestParam(defaultValue = "50") limit: Int,
    ): ApiResponse<List<ReconciliationResponse>> {
        val safeLimit = limit.coerceIn(1, 200)
        val items = paymentReconciliationService.getByResolution(resolution, safeLimit)
            .map { ReconciliationResponse.from(it) }
        return ApiResponse.success(items)
    }

    @PostMapping("/{reconciliationId}/resolve")
    fun resolveManualReview(
        @PathVariable reconciliationId: Long,
        @RequestBody(required = false) request: ResolveReconciliationRequest?,
    ): ApiResponse<ReconciliationResponse> {
        val resolved = paymentReconciliationService.resolveManualReview(reconciliationId, request?.detail)
        return ApiResponse.success(ReconciliationResponse.from(resolved))
    }
}
