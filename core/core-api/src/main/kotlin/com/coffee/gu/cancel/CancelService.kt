package com.coffee.gu.cancel

import com.coffee.gu.CancelEvent
import com.coffee.gu.PaymentGatewayCancel
import com.coffee.gu.order.ExternalOrderCanceler
import com.coffee.gu.order.Order
import com.coffee.gu.payment.PaymentGatewayProcessor
import com.coffee.gu.payment.PaymentReader
import org.springframework.stereotype.Service

@Service
class CancelService(
    private val cancelPreparer: CancelPreparer,
    private val paymentReader: PaymentReader,
    private val paymentGatewayProcessor: PaymentGatewayProcessor,
    private val cancelTxHandler: CancelTxHandler,
) : ExternalOrderCanceler {
    override fun cancel(order: Order) {
        cancel(order, CancelEvent(order.key))
    }

    fun cancel(order: Order, event: CancelEvent) {
        val payment = paymentReader.getByOrderKey(order.key)
        val reservedRewardCoupons = cancelPreparer.prepare(order, payment)
        try {
            paymentGatewayProcessor.cancelPayment(PaymentGatewayCancel(payment.externalPaymentKey ?: "", "구매자 변심"))
        } catch (e: Exception) {
            cancelPreparer.rollbackPrepare(reservedRewardCoupons)
            throw e
        }
        cancelTxHandler.completeCancelTx(order, payment, event)
    }
}
