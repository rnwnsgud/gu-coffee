package com.coffee.gu.api.controller.admin

import com.coffee.gu.api.controller.admin.response.OutboxEventResponse
import com.coffee.gu.enums.EventLogStatus
import com.coffee.gu.event.OutboxAdminService
import com.coffee.gu.response.ApiResponse
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/admin/v1/outbox")
class AdminOutboxController(
    private val outboxAdminService: OutboxAdminService,
) {
    @GetMapping("/events")
    fun getEvents(
        @RequestParam(defaultValue = "DEAD") status: EventLogStatus,
        @RequestParam(defaultValue = "50") limit: Int,
    ): ApiResponse<List<OutboxEventResponse>> {
        val safeLimit = limit.coerceIn(1, 200)
        val events = outboxAdminService.getEvents(status, safeLimit)
            .map { OutboxEventResponse.from(it) }
        return ApiResponse.success(events)
    }

    @PostMapping("/events/{eventId}/replay")
    fun replayEvent(
        @PathVariable eventId: String,
    ): ApiResponse<OutboxEventResponse> {
        val replayed = outboxAdminService.replay(eventId)
        return ApiResponse.success(OutboxEventResponse.from(replayed))
    }
}
