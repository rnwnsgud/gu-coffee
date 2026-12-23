package com.coffee.gu.support.event

import com.coffee.gu.EventDispatcher
import com.coffee.gu.EventLogRepository
import com.coffee.gu.EventRecoveryScheduler
import com.coffee.gu.enums.EventLogTarget
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.LocalDateTime

@Component
class InternalEventRecoveryScheduler(
    private val eventLogRepository: EventLogRepository,
    private val eventDispatchers: List<EventDispatcher>,
) : EventRecoveryScheduler {

    companion object {
        private val log = LoggerFactory.getLogger(InternalEventRecoveryScheduler::class.java)
        const val MAX_RETRY_LIMIT = 5
        const val CLAIM_LIMIT = 100
        val LEASE_DURATION: Duration = Duration.ofMinutes(2)
        private const val BASE_BACKOFF_SECONDS = 30L
        private const val MAX_BACKOFF_SECONDS = 1800L
    }

    @Scheduled(fixedRate = 5000)
    override fun republish() {
        val claimedLogs = eventLogRepository.claimRecoverableEventLogs(
            eventLogTarget = EventLogTarget.INTERNAL,
            limit = CLAIM_LIMIT,
            leaseDuration = LEASE_DURATION,
        )

        for (eventLog in claimedLogs) {
            val attemptCount = eventLog.retryCount ?: 0
            if (attemptCount > MAX_RETRY_LIMIT) {
                val reason = eventLog.lastError ?: "Outbox 이벤트 최대 재시도 횟수($MAX_RETRY_LIMIT) 초과"
                log.warn("Outbox 이벤트 재발행 한도 초과로 DEAD 전환: eventId={}, eventType={}", eventLog.eventId, eventLog.eventType)
                eventLogRepository.markAsDead(eventLog.eventId, reason)
                continue
            }

            val matchingDispatchers = eventDispatchers.filter { it.supports(eventLog.eventType) }
            if (matchingDispatchers.isEmpty()) {
                log.warn("지원하는 EventDispatcher 없음으로 DEAD 전환: eventId={}, eventType={}", eventLog.eventId, eventLog.eventType)
                eventLogRepository.markAsDead(eventLog.eventId, "지원하는 EventDispatcher가 없습니다: ${eventLog.eventType}")
                continue
            }

            try {
                matchingDispatchers.forEach { it.dispatch(eventLog.payload) }
            } catch (e: Exception) {
                val errorMessage = e.message ?: e::class.simpleName
                if (attemptCount >= MAX_RETRY_LIMIT) {
                    log.warn("Outbox 이벤트 재발행 {}회 실패로 DEAD 전환: eventId={}, eventType={}", attemptCount, eventLog.eventId, eventLog.eventType, e)
                    eventLogRepository.markAsDead(eventLog.eventId, errorMessage)
                } else {
                    val nextRetryAt = calculateNextRetryAt(attemptCount)
                    log.error(
                        "Outbox 이벤트 재발행 실패 (attempt={}, nextRetryAt={}): eventId={}",
                        attemptCount,
                        nextRetryAt,
                        eventLog.eventId,
                        e,
                    )
                    eventLogRepository.scheduleRetry(eventLog.eventId, nextRetryAt, errorMessage)
                }
            }
        }
    }

    internal fun calculateNextRetryAt(attemptCount: Int, now: LocalDateTime = LocalDateTime.now()): LocalDateTime {
        val shift = (attemptCount - 1).coerceIn(0, 10)
        val delaySeconds = (BASE_BACKOFF_SECONDS * (1L shl shift)).coerceAtMost(MAX_BACKOFF_SECONDS)
        return now.plusSeconds(delaySeconds)
    }
}
