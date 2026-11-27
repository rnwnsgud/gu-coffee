package com.coffee.gu.stamp

import com.coffee.gu.PaymentApprovedEvent
import com.coffee.gu.order.OrderReader
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import java.time.LocalDateTime

@Component
class PaymentApprovedEventListener(
    private val stampRewardManager: StampRewardManager,
    private val orderReader: OrderReader,
) {
    private val log = LoggerFactory.getLogger(PaymentApprovedEventListener::class.java)

    @Async("stampAsyncExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    fun handlePaymentApproved(event: PaymentApprovedEvent) {
        try {
            if (!event.hasAppliedCoupon) {
                val order = orderReader.getByOrderKey(event.orderKey)
                val stampQuantity = order.stampEligibleQuantity()
                if (stampQuantity > 0) {
                    val now = LocalDateTime.now()
                    stampRewardManager.reward(
                        principal = order.principal,
                        orderKey = order.key,
                        stampQuantity = stampQuantity,
                        expiredAt = now.plusDays(Stamp.EXPIRY_DAYS),
                        now = now,
                        storeId = order.storeId,
                    )
                }
            }
            stampRewardManager.completePaymentApprovedEvent(event)
            log.info("스탬프 적립 비동기 처리 완료: orderKey={}", event.orderKey)
        } catch (e: Exception) {
            log.error("스탬프 적립 비동기 처리 중 오류 발생 : orderKey={}, error={}", event.orderKey, e.message, e)
        }
    }
}
