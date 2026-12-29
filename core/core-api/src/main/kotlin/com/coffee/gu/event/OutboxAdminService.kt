package com.coffee.gu.event

import com.coffee.gu.EventLog
import com.coffee.gu.enums.EventLogStatus
import org.springframework.stereotype.Service

@Service
class OutboxAdminService(
    private val outboxAdminManager: OutboxAdminManager,
) {
    fun getEvents(status: EventLogStatus, limit: Int): List<EventLog> {
        return outboxAdminManager.findByStatus(status, limit)
    }

    fun replay(eventId: String): EventLog {
        return outboxAdminManager.replay(eventId)
    }
}
