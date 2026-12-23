package com.coffee.gu.stamp

import com.coffee.gu.EventLogRepository
import com.coffee.gu.PaymentApprovedEvent
import com.coffee.gu.Principal
import com.coffee.gu.StampEarnEvent
import com.coffee.gu.coupon.IssuedCouponRepository
import com.coffee.gu.enums.OrderState
import com.coffee.gu.event.OutboxEventPublisher
import com.coffee.gu.order.Order
import com.coffee.gu.order.OrderLine
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.BDDMockito.given
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import java.math.BigDecimal
import java.time.LocalDateTime

@ExtendWith(MockitoExtension::class)
class StampRewardManagerTest {

    @Mock
    private lateinit var stampRewardPlanner: StampRewardPlanner

    @Mock
    private lateinit var stampRepository: StampRepository

    @Mock
    private lateinit var issuedCouponRepository: IssuedCouponRepository

    @Mock
    private lateinit var eventLogRepository: EventLogRepository

    @Mock
    private lateinit var stampRecorder: StampRecorder

    @Mock
    private lateinit var outboxEventPublisher: OutboxEventPublisher

    @InjectMocks
    private lateinit var stampRewardManager: StampRewardManager

    @Test
    @DisplayName("DB 커밋 후 Kafka 오프셋 커밋 전 장애로 인해 이미 처리 완료된(isPublished=true) 이벤트가 재수신되면 중복 실행을 즉시 건너뛴다")
    fun stampToCouponWithIdempotency_skipsAlreadyPublishedEvent() {
        // given
        val principal = Principal.user("U100")
        val event = StampEarnEvent(principal, 1L, "강남점")
        given(eventLogRepository.isPublished(event.eventId)).willReturn(true)

        // when
        stampRewardManager.stampToCouponWithIdempotency(event)

        // then
        verify(stampRewardPlanner, never()).plan(event)
        verify(eventLogRepository, never()).publish(event)
    }

    @Test
    @DisplayName("이미 발행 완료된(isPublished=true) PaymentApprovedEvent가 재수신되면 스탬프 적립 및 publish를 건너뛴다")
    fun rewardForPaymentApproved_skipsAlreadyPublishedEvent() {
        // given
        val principal = Principal.user("U100")
        val orderKey = "ORDER-DUP-1"
        val event = PaymentApprovedEvent(orderKey = orderKey, hasAppliedCoupon = false)
        val line = OrderLine(null, orderKey, 1L, "아메리카노", null, null, 2L, BigDecimal("4500"), BigDecimal("9000"), true)
        val order = Order(orderKey, "아메리카노 2잔", principal, 1L, BigDecimal("9000"), OrderState.PAID, listOf(line))
        given(eventLogRepository.isPublished(event.eventId)).willReturn(true)

        // when
        stampRewardManager.rewardForPaymentApproved(event, order, LocalDateTime.of(2026, 12, 15, 21, 30))

        // then
        verify(stampRepository, never()).saveAll(any())
        verify(outboxEventPublisher, never()).publishOutboxEvent(any())
        verify(eventLogRepository, never()).publish(event)
    }
}
