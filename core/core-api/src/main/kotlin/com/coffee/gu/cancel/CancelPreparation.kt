package com.coffee.gu.cancel

import com.coffee.gu.coupon.IssuedCoupon
import com.coffee.gu.enums.PaymentState
import com.coffee.gu.payment.Payment

data class CancelPreparation(
    val payment: Payment,
    val previousState: PaymentState,
    val reservedRewardCoupons: List<IssuedCoupon>,
    val alreadyCanceled: Boolean,
)
