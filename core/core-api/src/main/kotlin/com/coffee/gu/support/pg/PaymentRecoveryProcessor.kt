package com.coffee.gu.support.pg

import com.coffee.gu.TransactionHistoryManager
import com.coffee.gu.enums.TransactionType
import com.coffee.gu.menu.LimitedMenuStockManager
import com.coffee.gu.menu.LimitedMenuStockTarget
import com.coffee.gu.order.Order
import com.coffee.gu.order.OrderManager
import com.coffee.gu.payment.Payment
import com.coffee.gu.payment.PaymentManager
import com.coffee.gu.payment.PaymentReader
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

@Component
class PaymentRecoveryProcessor(
    private val paymentReader: PaymentReader,
    private val paymentManager: PaymentManager,
    private val orderManager: OrderManager,
    private val limitedMenuStockManager: LimitedMenuStockManager,
    private val transactionHistoryManager: TransactionHistoryManager,
) {

    @Transactional
    fun claimPendingPayments(limit: Int): List<Payment> {
        return paymentReader.claimPendingPayments(limit)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun failUnapprovedPayment(order: Order, pendingPayment: Payment, code: String, message: String) {
        val payment = paymentReader.getByIdWithLock(pendingPayment.id)
        if (payment.isPaid || payment.isCanceled || payment.isFailed) {
            return
        }
        payment.fail()
        paymentManager.save(payment)
        orderManager.cancel(order)
        limitedMenuStockManager.releaseIfLimited(LimitedMenuStockTarget(order.key, order.toMenuQuantityMap()))
        transactionHistoryManager.record(TransactionType.PAYMENT_FAIL, order, payment, "$code $message", LocalDateTime.now())
    }

    @Transactional
    fun handleRetry(pendingPayment: Payment, maxRetryCount: Int) {
        pendingPayment.increaseRetryCount()
        if (pendingPayment.isRetryLimitExceeded(maxRetryCount)) {
            if (pendingPayment.isCancelPending) {
                pendingPayment.markManualReview()
            } else {
                pendingPayment.markUnknown()
            }
        }
        paymentManager.save(pendingPayment)
    }

    @Transactional
    fun handleExpireFail(pendingPayment: Payment) {
        pendingPayment.markManualReview()
        paymentManager.save(pendingPayment)
    }
}
