package com.coffee.gu.cancel

import com.coffee.gu.coupon.IssuedCoupon
import com.coffee.gu.enums.PaymentState
import com.coffee.gu.order.Order
import com.coffee.gu.payment.PaymentManager
import com.coffee.gu.payment.PaymentReader
import com.coffee.gu.stamp.StampRevertManager
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class CancelPreparer(
    private val cancelValidator: CancelValidator,
    private val paymentReader: PaymentReader,
    private val paymentManager: PaymentManager,
    private val stampRevertManager: StampRevertManager,
) {
    @Transactional
    fun prepare(order: Order): CancelPreparation {
        val payment = paymentReader.getByOrderKeyWithLock(order.key)
        if (payment.isCanceled) {
            return CancelPreparation(
                payment = payment,
                previousState = PaymentState.CANCELED,
                reservedRewardCoupons = emptyList(),
                alreadyCanceled = true,
            )
        }
        cancelValidator.validate(payment)
        val previousState = payment.state
        val reservedRewardCoupons = stampRevertManager.prepareCancel(order)
        if (!payment.isCancelPending) {
            payment.markCancelPending()
            paymentManager.save(payment)
        }
        return CancelPreparation(
            payment = payment,
            previousState = previousState,
            reservedRewardCoupons = reservedRewardCoupons,
            alreadyCanceled = false,
        )
    }

    @Transactional
    fun rollbackPrepare(
        orderKey: String,
        previousState: PaymentState,
        rewardCoupons: List<IssuedCoupon>,
        restorePaymentState: Boolean,
    ) {
        stampRevertManager.releaseCancelPreparation(rewardCoupons)
        if (restorePaymentState && previousState == PaymentState.SUCCESS) {
            val lockedPayment = paymentReader.getByOrderKeyWithLock(orderKey)
            if (lockedPayment.isCancelPending) {
                lockedPayment.restoreSuccess()
                paymentManager.save(lockedPayment)
            }
        }
    }
}
