package com.coffee.gu.event

import com.coffee.gu.BaseCustomIdEntity
import com.coffee.gu.EventLog
import com.coffee.gu.enums.EventLogStatus
import com.coffee.gu.enums.EventLogTarget
import com.coffee.gu.enums.EventType
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import java.time.LocalDateTime

@Table(
    name = "event_log",
    indexes = [
        Index(name = "idx_event_recovery", columnList = "is_published, event_log_target, status, created_at"),
        Index(name = "idx_event_claim", columnList = "event_log_target, status, next_retry_at, locked_until, created_at"),
    ]
)
@Entity
class EventLogEntity(
    @Id
    val eventId: String,
    @Enumerated(EnumType.STRING)
    val eventType: EventType,
    @Enumerated(EnumType.STRING)
    val eventLogTarget: EventLogTarget = EventLogTarget.INTERNAL,
    val payload: String,
    var isPublished: Boolean = false,
    @Enumerated(EnumType.STRING)
    var status: EventLogStatus = EventLogStatus.PENDING,
    var retryCount: Int = 0,
    var publishedAt: LocalDateTime? = null,
    var lockedUntil: LocalDateTime? = null,
    var nextRetryAt: LocalDateTime? = null,
    var lastError: String? = null,
    isNewEntity: Boolean = true,
) : BaseCustomIdEntity<String>(isNewEntity) {

    override fun getId(): String = eventId

    fun toModel(): EventLog {
        return EventLog(
            eventId = eventId,
            eventType = eventType,
            eventLogTarget = eventLogTarget,
            payload = payload,
            isPublished = isPublished,
            status = status,
            retryCount = retryCount,
            createdAt = createdAt,
            publishedAt = publishedAt,
            lockedUntil = lockedUntil,
            nextRetryAt = nextRetryAt,
            lastError = lastError,
        )
    }
}
