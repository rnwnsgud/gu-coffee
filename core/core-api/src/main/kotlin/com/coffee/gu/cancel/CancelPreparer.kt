package com.coffee.gu.cancel

import com.coffee.gu.coupon.IssuedCoupon
import com.coffee.gu.order.Order
import com.coffee.gu.payment.Payment
import com.coffee.gu.stamp.StampRevertManager
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class CancelPreparer(
    private val cancelValidator: CancelValidator,
    private val stampRevertManager: StampRevertManager,
) {
    @Transactional
    fun prepare(order: Order, payment: Payment): List<IssuedCoupon> {
        cancelValidator.validate(payment)
        return stampRevertManager.prepareCancel(order)
    }

    @Transactional
    fun rollbackPrepare(rewardCoupons: List<IssuedCoupon>) {
        stampRevertManager.releaseCancelPreparation(rewardCoupons)
    }
}
