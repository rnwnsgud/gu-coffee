package com.coffee.gu.event

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDateTime

interface EventLogJpaRepository : JpaRepository<EventLogEntity, String> {

    @Modifying
    @Query(
        value = """
            INSERT IGNORE INTO event_log (
                event_id, event_type, event_log_target, payload,
                is_published, status, retry_count, entity_status, created_at, updated_at
            ) VALUES (
                :eventId, :eventType, :eventLogTarget, :payload,
                false, 'PENDING', 0, 'ACTIVE', :now, :now
            )
        """,
        nativeQuery = true,
    )
    fun insertIgnore(
        @Param("eventId") eventId: String,
        @Param("eventType") eventType: String,
        @Param("eventLogTarget") eventLogTarget: String,
        @Param("payload") payload: String,
        @Param("now") now: LocalDateTime,
    ): Int
}
