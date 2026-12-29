package com.coffee.gu.api.controller.admin.response

import com.coffee.gu.EventLog
import com.coffee.gu.enums.EventLogStatus
import com.coffee.gu.enums.EventType
import java.time.LocalDateTime

data class OutboxEventResponse(
    val eventId: String,
    val eventType: EventType,
    val status: EventLogStatus,
    val isPublished: Boolean,
    val retryCount: Int,
    val lastError: String?,
    val nextRetryAt: LocalDateTime?,
    val lockedUntil: LocalDateTime?,
    val createdAt: LocalDateTime,
    val publishedAt: LocalDateTime?,
) {
    companion object {
        fun from(eventLog: EventLog): OutboxEventResponse {
            return OutboxEventResponse(
                eventId = eventLog.eventId,
                eventType = eventLog.eventType,
                status = eventLog.status,
                isPublished = eventLog.isPublished,
                retryCount = eventLog.retryCount ?: 0,
                lastError = eventLog.lastError,
                nextRetryAt = eventLog.nextRetryAt,
                lockedUntil = eventLog.lockedUntil,
                createdAt = eventLog.createdAt,
                publishedAt = eventLog.publishedAt,
            )
        }
    }
}
