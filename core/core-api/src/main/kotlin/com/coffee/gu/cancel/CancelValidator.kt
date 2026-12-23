package com.coffee.gu.cancel

import com.coffee.gu.CoreException
import com.coffee.gu.ErrorType
import com.coffee.gu.enums.PaymentState
import com.coffee.gu.payment.Payment
import org.springframework.stereotype.Component

@Component
class CancelValidator {
    fun validate(payment: Payment) {
        val isCancellableState = payment.state == PaymentState.SUCCESS ||
            (payment.state == PaymentState.CANCEL_PENDING && !payment.externalPaymentKey.isNullOrBlank()) ||
            (payment.state == PaymentState.FAILED && !payment.externalPaymentKey.isNullOrBlank())
        if (!isCancellableState) {
            throw CoreException(ErrorType.PAYMENT_INVALID_STATE)
        }
    }
}
