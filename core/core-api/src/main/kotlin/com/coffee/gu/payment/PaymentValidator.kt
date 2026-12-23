package com.coffee.gu.payment

import com.coffee.gu.CoreException
import com.coffee.gu.ErrorType
import com.coffee.gu.enums.PaymentState
import com.coffee.gu.order.Order
import org.springframework.stereotype.Component
import java.math.BigDecimal

@Component
class PaymentValidator {
    fun validate(payment: Payment, order: Order, amount: BigDecimal) {
        validateOwner(payment, order)
        validatePrepareState(payment)
        validateAmount(payment, amount)
    }

    private fun validateOwner(payment: Payment, order: Order) {
        if (payment.principal.key != order.principal.key) throw CoreException(ErrorType.NOT_FOUND_DATA)
    }

    private fun validatePrepareState(payment: Payment) {
        when (payment.state) {
            PaymentState.READY, PaymentState.FAILED -> return
            PaymentState.PENDING_PG -> throw CoreException(ErrorType.PAYMENT_INVALID_STATE, "이미 결제 승인 처리 중입니다.")
            PaymentState.CANCEL_PENDING -> throw CoreException(ErrorType.PAYMENT_INVALID_STATE, "결제 취소 보상이 진행 중인 주문입니다.")
            PaymentState.UNKNOWN, PaymentState.MANUAL_REVIEW -> throw CoreException(
                ErrorType.PAYMENT_INVALID_STATE,
                "결제 상태 확인이 필요하여 재결제를 진행할 수 없습니다.",
            )
            PaymentState.SUCCESS -> throw CoreException(ErrorType.ORDER_ALREADY_PAID)
            PaymentState.CANCELED -> throw CoreException(ErrorType.PAYMENT_INVALID_STATE, "결제 승인 준비를 할 수 없는 상태입니다.")
        }
    }

    private fun validateAmount(payment: Payment, amount: BigDecimal) {
        if (payment.amount.compareTo(amount) != 0) throw CoreException(ErrorType.PAYMENT_AMOUNT_MISMATCH)
    }
}
