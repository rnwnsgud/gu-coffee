package com.coffee.gu

import com.coffee.gu.enums.EventLogStatus
import com.coffee.gu.enums.EventLogTarget
import java.time.Duration
import java.time.LocalDateTime

interface EventLogRepository {
    fun saveIfNotExists(event: Event): Boolean
    /**
     * 반드시 기존 비즈니스 트랜잭션 내부에서 호출되어야 합니다. @Transactional(propagation = Propagation.MANDATORY)
     * event_log 행에 배타 락(PESSIMISTIC_WRITE)을 획득한 뒤 발행 완료 여부를 반환합니다.
     */
    fun isPublished(eventId: String): Boolean

    /**
     * 반드시 기존 비즈니스 트랜잭션 내부에서 호출되어야 합니다. @Transactional(propagation = Propagation.MANDATORY)
     */
    fun publish(event: Event)

    fun claimRecoverableEventLogs(
        eventLogTarget: EventLogTarget,
        limit: Int,
        leaseDuration: Duration,
    ): List<EventLog>

    fun scheduleRetry(eventId: String, nextRetryAt: LocalDateTime, lastError: String?)
    fun markAsDead(eventId: String, lastError: String? = null)
    fun findByStatus(status: EventLogStatus, limit: Int): List<EventLog>
    fun findByEventId(eventId: String): EventLog?
    fun resetForReplay(eventId: String): Boolean
}
