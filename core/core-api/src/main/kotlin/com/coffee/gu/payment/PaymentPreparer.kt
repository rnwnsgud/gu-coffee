package com.coffee.gu.payment

import com.coffee.gu.CoreException
import com.coffee.gu.ErrorType
import com.coffee.gu.PGPayment
import com.coffee.gu.coupon.IssuedCouponFinder
import com.coffee.gu.order.Order
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class PaymentPreparer(
    private val paymentReader: PaymentReader,
    private val paymentValidator: PaymentValidator,
    private val paymentManager: PaymentManager,
    private val issuedCouponFinder: IssuedCouponFinder,
) {
    @Transactional
    fun prepare(order: Order, pgPayment: PGPayment): Payment {
        val payment = paymentReader.getByOrderKeyWithLock(order.key)
        paymentValidator.validate(payment, order, pgPayment.amount)
        payment.issuedCouponId?.let { issuedCouponId ->
            val issuedCoupon = issuedCouponFinder.getByIdWithLock(issuedCouponId)
            if (issuedCoupon.principal != payment.principal) {
                throw CoreException(ErrorType.UNAUTHORIZED, null)
            }
            if (!issuedCoupon.isUsable) {
                throw CoreException(ErrorType.INVALID_REQUEST, "사용 가능한 상태의 쿠폰이 아닙니다.")
            }
        }
        return paymentManager.prepare(payment)
    }
}
