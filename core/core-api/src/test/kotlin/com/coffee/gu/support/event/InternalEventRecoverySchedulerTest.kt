package com.coffee.gu.support.event

import com.coffee.gu.EventDispatcher
import com.coffee.gu.EventLog
import com.coffee.gu.EventLogRepository
import com.coffee.gu.enums.EventLogStatus
import com.coffee.gu.enums.EventLogTarget
import com.coffee.gu.enums.EventType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.BDDMockito.willThrow
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import java.time.LocalDateTime

class InternalEventRecoverySchedulerTest {

    private val eventLogRepository: EventLogRepository = mock()
    private val cancelDispatcher: EventDispatcher = mock()

    private val scheduler = InternalEventRecoveryScheduler(
        eventLogRepository = eventLogRepository,
        eventDispatchers = listOf(cancelDispatcher),
    )

    @Test
    @DisplayName("클레임된 이벤트가 디스패치 중 실패하면 지수 백오프 시각과 에러 메시지로 scheduleRetry를 호출한다")
    fun republish_WhenDispatchFailsUnderMaxRetry_ShouldScheduleRetryWithBackoff() {
        val log = EventLog(
            eventId = "EVT-1",
            eventType = EventType.CANCEL,
            eventLogTarget = EventLogTarget.INTERNAL,
            payload = """{"orderKey":"ORD-1"}""",
            isPublished = false,
            status = EventLogStatus.PROCESSING,
            retryCount = 2,
            createdAt = LocalDateTime.now().minusMinutes(10),
        )
        given(
            eventLogRepository.claimRecoverableEventLogs(
                EventLogTarget.INTERNAL,
                InternalEventRecoveryScheduler.CLAIM_LIMIT,
                InternalEventRecoveryScheduler.LEASE_DURATION,
            ),
        ).willReturn(listOf(log))
        given(cancelDispatcher.supports(EventType.CANCEL)).willReturn(true)
        willThrow(RuntimeException("PG 일시 장애")).given(cancelDispatcher).dispatch(log.payload)

        scheduler.republish()

        val nextRetryCaptor = argumentCaptor<LocalDateTime>()
        verify(eventLogRepository).scheduleRetry(eq("EVT-1"), nextRetryCaptor.capture(), eq("PG 일시 장애"))
        assertThat(nextRetryCaptor.firstValue).isAfter(LocalDateTime.now().plusSeconds(45))
        verify(eventLogRepository, never()).markAsDead(any(), any())
    }

    @Test
    @DisplayName("5회차 디스패치도 실패하면 DEAD 상태로 전환하고 마지막 오류를 기록한다")
    fun republish_WhenDispatchFailsAtMaxRetry_ShouldMarkAsDead() {
        val log = EventLog(
            eventId = "EVT-DEAD",
            eventType = EventType.CANCEL,
            eventLogTarget = EventLogTarget.INTERNAL,
            payload = """{"orderKey":"ORD-DEAD"}""",
            isPublished = false,
            status = EventLogStatus.PROCESSING,
            retryCount = InternalEventRecoveryScheduler.MAX_RETRY_LIMIT,
            createdAt = LocalDateTime.now().minusMinutes(30),
        )
        given(
            eventLogRepository.claimRecoverableEventLogs(
                EventLogTarget.INTERNAL,
                InternalEventRecoveryScheduler.CLAIM_LIMIT,
                InternalEventRecoveryScheduler.LEASE_DURATION,
            ),
        ).willReturn(listOf(log))
        given(cancelDispatcher.supports(EventType.CANCEL)).willReturn(true)
        willThrow(RuntimeException("치명적 장애")).given(cancelDispatcher).dispatch(log.payload)

        scheduler.republish()

        verify(eventLogRepository).markAsDead("EVT-DEAD", "치명적 장애")
        verify(eventLogRepository, never()).scheduleRetry(any(), any(), any())
    }

    @Test
    @DisplayName("비동기 리스너 무응답 등으로 lease가 만료되어 6회차 클레임된 이벤트는 즉시 DEAD로 전환한다")
    fun republish_WhenAttemptExceedsMaxRetry_ShouldMarkAsDeadWithoutDispatch() {
        val log = EventLog(
            eventId = "EVT-STALE",
            eventType = EventType.CANCEL,
            eventLogTarget = EventLogTarget.INTERNAL,
            payload = """{"orderKey":"ORD-STALE"}""",
            isPublished = false,
            status = EventLogStatus.PROCESSING,
            retryCount = InternalEventRecoveryScheduler.MAX_RETRY_LIMIT + 1,
            createdAt = LocalDateTime.now().minusHours(1),
            lastError = "이전 실패 사유",
        )
        given(
            eventLogRepository.claimRecoverableEventLogs(
                EventLogTarget.INTERNAL,
                InternalEventRecoveryScheduler.CLAIM_LIMIT,
                InternalEventRecoveryScheduler.LEASE_DURATION,
            ),
        ).willReturn(listOf(log))

        scheduler.republish()

        verify(eventLogRepository).markAsDead("EVT-STALE", "이전 실패 사유")
        verify(cancelDispatcher, never()).dispatch(any())
    }
}
