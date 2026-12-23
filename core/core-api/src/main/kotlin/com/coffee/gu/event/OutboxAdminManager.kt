package com.coffee.gu.event

import com.coffee.gu.CoreException
import com.coffee.gu.ErrorType
import com.coffee.gu.EventDispatcher
import com.coffee.gu.EventLog
import com.coffee.gu.EventLogRepository
import com.coffee.gu.enums.EventLogStatus
import org.springframework.stereotype.Component

@Component
class OutboxAdminManager(
    private val eventLogRepository: EventLogRepository,
    private val eventDispatchers: List<EventDispatcher>,
) {
    fun findByStatus(status: EventLogStatus, limit: Int): List<EventLog> {
        return eventLogRepository.findByStatus(status, limit)
    }

    fun replay(eventId: String): EventLog {
        val eventLog = eventLogRepository.findByEventId(eventId)
            ?: throw CoreException(ErrorType.NOT_FOUND_DATA, "아웃박스 이벤트를 찾을 수 없습니다: $eventId")
        if (eventLog.isPublished || eventLog.status == EventLogStatus.SUCCESS) {
            throw CoreException(ErrorType.INVALID_REQUEST, "이미 발행 완료된 아웃박스 이벤트는 재처리할 수 없습니다: $eventId")
        }
        val matchingDispatchers = eventDispatchers.filter { it.supports(eventLog.eventType) }
        if (matchingDispatchers.isEmpty()) {
            throw CoreException(ErrorType.INVALID_REQUEST, "지원하는 EventDispatcher가 없습니다: ${eventLog.eventType}")
        }
        val reset = eventLogRepository.resetForReplay(eventId)
        if (!reset) {
            throw CoreException(ErrorType.INVALID_REQUEST, "아웃박스 이벤트 재처리 초기화에 실패했습니다: $eventId")
        }
        matchingDispatchers.forEach { it.dispatch(eventLog.payload) }
        return eventLogRepository.findByEventId(eventId) ?: eventLog
    }
}
