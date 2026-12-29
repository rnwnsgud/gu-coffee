package com.coffee.gu.cancel

import com.coffee.gu.CancelEvent
import com.coffee.gu.EventLogRepository
import com.coffee.gu.order.Order
import com.coffee.gu.payment.Payment
import com.coffee.gu.payment.PaymentManager
import com.coffee.gu.payment.PaymentReader
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Component
class CancelTxHandler(
    private val paymentReader: PaymentReader,
    private val paymentManager: PaymentManager,
    private val cancelRollbacker: CancelRollbacker,
    private val cancelRecorder: CancelRecorder,
    private val eventLogRepository: EventLogRepository,
) {
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun completeCancelTx(
        order: Order,
        payment: Payment,
        event: CancelEvent,
        externalCancelKey: String,
        reason: String = "Cancel processed",
    ) {
        val lockedPayment = paymentReader.getByIdWithLock(payment.id)
        if (lockedPayment.isCanceled) {
            eventLogRepository.publish(event)
            return
        }
        lockedPayment.cancel()
        paymentManager.save(lockedPayment)
        cancelRollbacker.rollback(order, lockedPayment)
        cancelRecorder.record(lockedPayment, order, externalCancelKey, reason)
        eventLogRepository.publish(event)
    }
}
