package com.coffee.gu.payment

import com.coffee.gu.CoreException
import com.coffee.gu.ErrorType
import com.coffee.gu.PGConfirmResult
import com.coffee.gu.enums.PaymentMethod
import com.coffee.gu.order.Order
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

@Component
class PaymentManager(
    private val paymentRepository: PaymentRepository,
) {
    fun createPayment(order: Order, paymentDiscount: PaymentDiscount): Long {
        return try {
            val payment = paymentRepository.save(Payment.create(order, paymentDiscount))
            payment.id
        } catch (e: DataIntegrityViolationException) {
            throw CoreException(ErrorType.PAYMENT_ALREADY_EXISTS)
        }
    }

    @Transactional
    fun pay(payment: Payment, result: PGConfirmResult) {
        payment.success(
            result.paymentKey,
            result.paymentMethod ?: PaymentMethod.CARD,
            result.approveCode,
            result.approvedAt ?: LocalDateTime.now()
        )
        paymentRepository.save(payment)
    }

    fun prepare(payment: Payment): Payment {
        payment.prepare()
        return paymentRepository.save(payment)
    }

    fun save(payment: Payment): Payment {
        return paymentRepository.save(payment)
    }
}
