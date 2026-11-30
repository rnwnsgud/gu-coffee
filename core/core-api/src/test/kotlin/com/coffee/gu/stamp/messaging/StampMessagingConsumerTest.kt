package com.coffee.gu.stamp.messaging

import com.coffee.gu.Principal
import com.coffee.gu.StampEarnEvent
import com.coffee.gu.stamp.StampRewardManager
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify

class StampMessagingConsumerTest {

    private val stampRewardManager: StampRewardManager = mock()
    private val consumer = StampMessagingConsumer(stampRewardManager)

    @Test
    @DisplayName("이벤트를 수신하면 StampRewardManager의 멱등 적립 메서드를 정상 호출한다")
    fun consume_success() {
        // given
        val event = StampEarnEvent(Principal.user("123"), 1L, "강남점")

        // when
        consumer.consume(event)

        // then
        verify(stampRewardManager).stampToCouponWithIdempotency(event)
    }

    @Test
    @DisplayName("StampRewardManager 처리 중 예외가 발생하면 예외를 상위로 전파한다")
    fun consume_error_propagation() {
        // given
        val event = StampEarnEvent(Principal.user("123"), 1L, "강남점")
        doThrow(RuntimeException("DB Lock timeout")).`when`(stampRewardManager).stampToCouponWithIdempotency(event)

        // when & then
        assertThrows<RuntimeException> {
            consumer.consume(event)
        }
        verify(stampRewardManager).stampToCouponWithIdempotency(event)
    }
}
