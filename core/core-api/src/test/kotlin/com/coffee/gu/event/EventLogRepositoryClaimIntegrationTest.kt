package com.coffee.gu.event

import com.coffee.gu.CancelEvent
import com.coffee.gu.EventLogRepository
import com.coffee.gu.PaymentApprovedEvent
import com.coffee.gu.enums.EventLogStatus
import com.coffee.gu.enums.EventLogTarget
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.annotation.DirtiesContext
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Duration
import java.time.LocalDateTime

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class EventLogRepositoryClaimIntegrationTest {

    @Autowired
    private lateinit var eventLogRepository: EventLogRepository

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun setUp() {
        jdbcTemplate.update("DELETE FROM event_log")
    }

    @Test
    @DisplayName("claimRecoverableEventLogs는 5분 경과된 PENDING 이벤트를 PROCESSING으로 선점하고, lease 만료 전에는 중복 클레임되지 않으며 만료 후 재클레임된다")
    fun claimRecoverableEventLogs_LeaseAndStaleRecovery() {
        val event = CancelEvent("ORD-OUTBOX-1")
        eventLogRepository.saveIfNotExists(event)
        jdbcTemplate.update(
            "UPDATE event_log SET created_at = ? WHERE event_id = ?",
            Timestamp.valueOf(LocalDateTime.now().minusMinutes(10)),
            event.eventId,
        )

        // 1차 클레임: PENDING -> PROCESSING, retryCount 0 -> 1
        val firstClaim = eventLogRepository.claimRecoverableEventLogs(
            EventLogTarget.INTERNAL,
            limit = 10,
            leaseDuration = Duration.ofMinutes(2),
        )
        assertThat(firstClaim).hasSize(1)
        assertThat(firstClaim.first().status).isEqualTo(EventLogStatus.PROCESSING)
        assertThat(firstClaim.first().retryCount).isEqualTo(1)

        // 2차 클레임(lease 유효): 다른 인스턴스가 진입해도 중복 클레임되지 않음
        val secondClaim = eventLogRepository.claimRecoverableEventLogs(
            EventLogTarget.INTERNAL,
            limit = 10,
            leaseDuration = Duration.ofMinutes(2),
        )
        assertThat(secondClaim).isEmpty()

        // lease 만료 시뮬레이션(프로세스 크래시 가정) -> 3차 클레임에서 안전 회수
        jdbcTemplate.update(
            "UPDATE event_log SET locked_until = ? WHERE event_id = ?",
            Timestamp.valueOf(LocalDateTime.now().minusSeconds(10)),
            event.eventId,
        )
        val recoveredClaim = eventLogRepository.claimRecoverableEventLogs(
            EventLogTarget.INTERNAL,
            limit = 10,
            leaseDuration = Duration.ofMinutes(2),
        )
        assertThat(recoveredClaim).hasSize(1)
        assertThat(recoveredClaim.first().retryCount).isEqualTo(2)
    }

    @Test
    @DisplayName("scheduleRetry로 미래 백오프 시각이 설정되면 해당 시각 전에는 클레임되지 않고, DEAD 전환 후 resetForReplay로 초기화된다")
    fun scheduleRetryAndDeadReplay() {
        val event = CancelEvent("ORD-OUTBOX-2")
        eventLogRepository.saveIfNotExists(event)
        jdbcTemplate.update(
            "UPDATE event_log SET created_at = ? WHERE event_id = ?",
            Timestamp.valueOf(LocalDateTime.now().minusMinutes(10)),
            event.eventId,
        )

        eventLogRepository.scheduleRetry(event.eventId, LocalDateTime.now().plusMinutes(5), "PG 타임아웃")
        val beforeDue = eventLogRepository.claimRecoverableEventLogs(EventLogTarget.INTERNAL, 10, Duration.ofMinutes(2))
        assertThat(beforeDue).isEmpty()

        eventLogRepository.markAsDead(event.eventId, "최대 재시도 초과")
        val deadLogs = eventLogRepository.findByStatus(EventLogStatus.DEAD, 10)
        assertThat(deadLogs).hasSize(1)
        assertThat(deadLogs.first().lastError).isEqualTo("최대 재시도 초과")

        val reset = eventLogRepository.resetForReplay(event.eventId)
        assertThat(reset).isTrue()

        val replayed = eventLogRepository.findByEventId(event.eventId)
        assertThat(replayed).isNotNull
        assertThat(replayed!!.status).isEqualTo(EventLogStatus.PENDING)
        assertThat(replayed.retryCount).isEqualTo(0)
        assertThat(replayed.lastError).isNull()
    }

    @Test
    @DisplayName("동일 트랜잭션 내에서 같은 eventId로 saveIfNotExists를 중복 호출해도 rollback-only 오염 없이 false를 반환하고 정상 커밋된다")
    fun saveIfNotExists_duplicateEventIdWithinSameTransactionDoesNotMarkRollbackOnly() {
        val txTemplate = TransactionTemplate(transactionManager)
        val duplicateEventId = "FIXED-EVENT-ID-DUP-1"
        val firstEvent = PaymentApprovedEvent(orderKey = "ORD-DUP-1", hasAppliedCoupon = false, eventId = duplicateEventId)
        val secondEvent = PaymentApprovedEvent(orderKey = "ORD-DUP-1", hasAppliedCoupon = false, eventId = duplicateEventId)

        val results = txTemplate.execute {
            val firstSaved = eventLogRepository.saveIfNotExists(firstEvent)
            val secondSaved = eventLogRepository.saveIfNotExists(secondEvent)
            firstSaved to secondSaved
        }

        assertThat(results).isEqualTo(true to false)
        val rowCount = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM event_log WHERE event_id = ?",
            Int::class.java,
            duplicateEventId,
        )
        assertThat(rowCount).isEqualTo(1)
    }

    @Test
    @DisplayName("상위 비즈니스 트랜잭션이 롤백되면 saveIfNotExists로 기록한 Outbox 레코드도 함께 롤백된다")
    fun saveIfNotExists_rollsBackWithOuterBusinessTransaction() {
        val txTemplate = TransactionTemplate(transactionManager)
        val eventId = "FIXED-EVENT-ID-ROLLBACK-1"
        val event = PaymentApprovedEvent(orderKey = "ORD-RB-1", hasAppliedCoupon = false, eventId = eventId)

        assertThatThrownBy {
            txTemplate.executeWithoutResult {
                val saved = eventLogRepository.saveIfNotExists(event)
                assertThat(saved).isTrue()
                throw IllegalStateException("비즈니스 트랜잭션 실패 시뮬레이션")
            }
        }.isInstanceOf(IllegalStateException::class.java)

        val rowCount = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM event_log WHERE event_id = ?",
            Int::class.java,
            eventId,
        )
        assertThat(rowCount).isEqualTo(0)
    }
}
