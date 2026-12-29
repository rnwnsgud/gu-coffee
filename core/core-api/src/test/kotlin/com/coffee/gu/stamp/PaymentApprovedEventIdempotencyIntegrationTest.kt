package com.coffee.gu.stamp

import com.coffee.gu.EventLogRepository
import com.coffee.gu.PaymentApprovedEvent
import com.coffee.gu.Principal
import com.coffee.gu.enums.EventLogStatus
import com.coffee.gu.enums.EventType
import com.coffee.gu.enums.OrderState
import com.coffee.gu.enums.StoreStatus
import com.coffee.gu.order.Order
import com.coffee.gu.order.OrderLine
import com.coffee.gu.store.BusinessInformation
import com.coffee.gu.store.SalesInformation
import com.coffee.gu.store.Store
import com.coffee.gu.store.StoreLocation
import com.coffee.gu.store.StoreRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.time.LocalDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
class PaymentApprovedEventIdempotencyIntegrationTest {

    @Autowired
    private lateinit var stampRewardManager: StampRewardManager

    @Autowired
    private lateinit var stampRepository: StampRepository

    @Autowired
    private lateinit var storeRepository: StoreRepository

    @Autowired
    private lateinit var eventLogRepository: EventLogRepository

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private lateinit var store: Store

    @BeforeEach
    fun setUp() {
        val location = StoreLocation("서울 강남구", 37.5, 127.0)
        val salesInfo = SalesInformation(location, emptyList(), "02-123-4567")
        val busiInfo = BusinessInformation("김사장", "구커피 동시성점", "111-22-33333", "서울 강남구")
        store = storeRepository.save(Store(0L, "강남동시성점", "CONC-${UUID.randomUUID().toString().take(8)}", StoreStatus.OPEN, salesInfo, busiInfo))
    }

    @Test
    @DisplayName("동일한 PaymentApprovedEvent가 여러 스레드에서 동시에 실행되어도 event_log 비관적 락으로 스탬프·이력·후속 이벤트는 정확히 1회만 처리된다")
    fun concurrentRewardForSamePaymentApprovedEventExecutesExactlyOnce() {
        // given
        val orderKey = "ORDER-STAMP-CONC-${UUID.randomUUID()}"
        val principal = Principal.user("U-STAMP-CONC-${UUID.randomUUID().toString().take(8)}")
        val line = OrderLine(null, orderKey, store.id, "아메리카노", null, null, 2L, BigDecimal("4500.00"), BigDecimal("9000.00"), true)
        val order = Order(orderKey, "아메리카노 2잔", principal, store.id, BigDecimal("9000.00"), OrderState.PAID, listOf(line))
        val event = PaymentApprovedEvent(orderKey = orderKey, hasAppliedCoupon = false)
        eventLogRepository.saveIfNotExists(event)

        val threadCount = 8
        val executor = Executors.newFixedThreadPool(threadCount)
        val readyLatch = CountDownLatch(threadCount)
        val startLatch = CountDownLatch(1)
        val doneLatch = CountDownLatch(threadCount)
        val errors = mutableListOf<Throwable>()
        val fixedNow = LocalDateTime.of(2026, 12, 15, 21, 30, 0)

        // when
        repeat(threadCount) {
            executor.submit {
                try {
                    readyLatch.countDown()
                    startLatch.await(5, TimeUnit.SECONDS)
                    stampRewardManager.rewardForPaymentApproved(event, order, fixedNow)
                } catch (t: Throwable) {
                    synchronized(errors) { errors.add(t) }
                } finally {
                    doneLatch.countDown()
                }
            }
        }

        assertThat(readyLatch.await(5, TimeUnit.SECONDS)).isTrue()
        startLatch.countDown()
        assertThat(doneLatch.await(15, TimeUnit.SECONDS)).isTrue()
        executor.shutdown()

        // then
        assertThat(errors).isEmpty()
        assertThat(stampRepository.findByOrderKey(orderKey)).hasSize(2)

        val historyCount = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM stamp_history WHERE principal_key = ?",
            Int::class.java,
            principal.key,
        )
        assertThat(historyCount).isEqualTo(1)

        val stampEarnEventCount = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM event_log WHERE event_type = ? AND payload LIKE ?",
            Int::class.java,
            EventType.STAMP_EARN.name,
            "%${principal.key}%",
        )
        assertThat(stampEarnEventCount).isEqualTo(1)

        val eventLog = eventLogRepository.findByEventId(event.eventId)
        assertThat(eventLog).isNotNull
        assertThat(eventLog!!.isPublished).isTrue()
        assertThat(eventLog.status).isEqualTo(EventLogStatus.SUCCESS)
    }
}
