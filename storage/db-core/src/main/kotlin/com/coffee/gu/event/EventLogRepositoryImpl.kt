package com.coffee.gu.event

import com.coffee.gu.Event
import com.coffee.gu.EventLog
import com.coffee.gu.EventLogRepository
import com.coffee.gu.enums.EventLogStatus
import com.coffee.gu.enums.EventLogTarget
import com.coffee.gu.event.QEventLogEntity.eventLogEntity
import com.querydsl.jpa.impl.JPAQueryFactory
import jakarta.persistence.LockModeType
import org.hibernate.jpa.AvailableHints
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.time.LocalDateTime

@Repository
class EventLogRepositoryImpl(
    private val eventLogJpaRepository: EventLogJpaRepository,
    private val jpaQueryFactory: JPAQueryFactory,
    private val jsonMapper: JsonMapper,
) : EventLogRepository {

    companion object {
        private const val INITIAL_DELAY_MINUTES = 5L
        private const val MAX_ERROR_LENGTH = 500
    }

    @Transactional
    override fun saveIfNotExists(event: Event): Boolean {
        val payload = jsonMapper.writeValueAsString(event)
        val inserted = eventLogJpaRepository.insertIgnore(
            eventId = event.eventId,
            eventType = event.eventType.name,
            eventLogTarget = EventLogTarget.INTERNAL.name,
            payload = payload,
            now = LocalDateTime.now(),
        )
        return inserted > 0
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun isPublished(eventId: String): Boolean {
        val eventLog = jpaQueryFactory
            .selectFrom(eventLogEntity)
            .where(eventLogEntity.eventId.eq(eventId))
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .fetchOne()
        return eventLog?.isPublished == true
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun publish(event: Event) {
        val now = LocalDateTime.now()
        jpaQueryFactory
            .update(eventLogEntity)
            .set(eventLogEntity.isPublished, true)
            .set(eventLogEntity.status, EventLogStatus.SUCCESS)
            .set(eventLogEntity.publishedAt, now)
            .set(eventLogEntity.lockedUntil, null as LocalDateTime?)
            .set(eventLogEntity.nextRetryAt, null as LocalDateTime?)
            .set(eventLogEntity.lastError, null as String?)
            .set(eventLogEntity.updatedAt, now)
            .where(eventLogEntity.eventId.eq(event.eventId))
            .execute()
    }

    @Transactional
    override fun claimRecoverableEventLogs(
        eventLogTarget: EventLogTarget,
        limit: Int,
        leaseDuration: Duration,
    ): List<EventLog> {
        val now = LocalDateTime.now()
        val createdBefore = now.minusMinutes(INITIAL_DELAY_MINUTES)
        val leaseUntil = now.plus(leaseDuration)

        val pendingDueCondition = eventLogEntity.status.eq(EventLogStatus.PENDING)
            .and(eventLogEntity.createdAt.before(createdBefore))
            .and(
                eventLogEntity.nextRetryAt.isNull
                    .or(eventLogEntity.nextRetryAt.loe(now)),
            )

        val staleProcessingCondition = eventLogEntity.status.eq(EventLogStatus.PROCESSING)
            .and(eventLogEntity.lockedUntil.isNotNull)
            .and(eventLogEntity.lockedUntil.loe(now))

        val claimedLogs = jpaQueryFactory
            .selectFrom(eventLogEntity)
            .where(
                eventLogEntity.isPublished.isFalse,
                eventLogEntity.eventLogTarget.eq(eventLogTarget),
                pendingDueCondition.or(staleProcessingCondition),
            )
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .setHint(AvailableHints.HINT_SPEC_LOCK_TIMEOUT, -2)
            .orderBy(eventLogEntity.createdAt.asc())
            .limit(limit.toLong())
            .fetch()

        if (claimedLogs.isEmpty()) return emptyList()

        val claimedIds = claimedLogs.map { it.eventId }
        jpaQueryFactory
            .update(eventLogEntity)
            .set(eventLogEntity.status, EventLogStatus.PROCESSING)
            .set(eventLogEntity.lockedUntil, leaseUntil)
            .set(eventLogEntity.retryCount, eventLogEntity.retryCount.add(1))
            .set(eventLogEntity.updatedAt, now)
            .where(eventLogEntity.eventId.`in`(claimedIds))
            .execute()

        return claimedLogs.map { log ->
            EventLog(
                eventId = log.eventId,
                eventType = log.eventType,
                eventLogTarget = log.eventLogTarget,
                payload = log.payload,
                isPublished = log.isPublished,
                status = EventLogStatus.PROCESSING,
                retryCount = log.retryCount + 1,
                createdAt = log.createdAt,
                publishedAt = log.publishedAt,
                lockedUntil = leaseUntil,
                nextRetryAt = log.nextRetryAt,
                lastError = log.lastError,
            )
        }
    }

    @Transactional
    override fun scheduleRetry(eventId: String, nextRetryAt: LocalDateTime, lastError: String?) {
        val now = LocalDateTime.now()
        jpaQueryFactory
            .update(eventLogEntity)
            .set(eventLogEntity.status, EventLogStatus.PENDING)
            .set(eventLogEntity.lockedUntil, null as LocalDateTime?)
            .set(eventLogEntity.nextRetryAt, nextRetryAt)
            .set(eventLogEntity.lastError, lastError?.take(MAX_ERROR_LENGTH))
            .set(eventLogEntity.updatedAt, now)
            .where(eventLogEntity.eventId.eq(eventId))
            .execute()
    }

    @Transactional
    override fun markAsDead(eventId: String, lastError: String?) {
        val now = LocalDateTime.now()
        jpaQueryFactory
            .update(eventLogEntity)
            .set(eventLogEntity.status, EventLogStatus.DEAD)
            .set(eventLogEntity.lockedUntil, null as LocalDateTime?)
            .set(eventLogEntity.nextRetryAt, null as LocalDateTime?)
            .set(eventLogEntity.lastError, lastError?.take(MAX_ERROR_LENGTH))
            .set(eventLogEntity.updatedAt, now)
            .where(eventLogEntity.eventId.eq(eventId))
            .execute()
    }

    override fun findByStatus(status: EventLogStatus, limit: Int): List<EventLog> {
        return jpaQueryFactory
            .selectFrom(eventLogEntity)
            .where(eventLogEntity.status.eq(status))
            .orderBy(eventLogEntity.createdAt.desc())
            .limit(limit.toLong())
            .fetch()
            .map { it.toModel() }
    }

    override fun findByEventId(eventId: String): EventLog? {
        return eventLogJpaRepository.findByIdOrNull(eventId)?.toModel()
    }

    @Transactional
    override fun resetForReplay(eventId: String): Boolean {
        val now = LocalDateTime.now()
        val updated = jpaQueryFactory
            .update(eventLogEntity)
            .set(eventLogEntity.isPublished, false)
            .set(eventLogEntity.status, EventLogStatus.PENDING)
            .set(eventLogEntity.retryCount, 0)
            .set(eventLogEntity.lockedUntil, null as LocalDateTime?)
            .set(eventLogEntity.nextRetryAt, null as LocalDateTime?)
            .set(eventLogEntity.lastError, null as String?)
            .set(eventLogEntity.updatedAt, now)
            .where(
                eventLogEntity.eventId.eq(eventId),
                eventLogEntity.status.ne(EventLogStatus.SUCCESS),
            )
            .execute()
        return updated > 0
    }
}
