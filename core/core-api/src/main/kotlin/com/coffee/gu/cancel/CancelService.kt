package com.coffee.gu.cancel

import com.coffee.gu.CancelEvent
import com.coffee.gu.PaymentGatewayCancel
import com.coffee.gu.PaymentGatewayNonRetryableException
import com.coffee.gu.idempotency.ApiIdempotencyHandler
import com.coffee.gu.order.ExternalOrderCanceler
import com.coffee.gu.order.Order
import com.coffee.gu.payment.PaymentGatewayProcessor
import org.springframework.stereotype.Service

@Service
class CancelService(
    private val cancelPreparer: CancelPreparer,
    private val paymentGatewayProcessor: PaymentGatewayProcessor,
    private val cancelTxHandler: CancelTxHandler,
    private val apiIdempotencyHandler: ApiIdempotencyHandler,
) : ExternalOrderCanceler {

    companion object {
        private const val ENDPOINT_CANCEL = "POST:/v1/cancel"
    }

    override fun cancel(order: Order) {
        cancel(order, CancelEvent(order.key))
    }

    fun cancel(order: Order, idempotencyKey: String?) {
        apiIdempotencyHandler.executeUnit(
            principalKey = order.principal.key,
            endpoint = ENDPOINT_CANCEL,
            idempotencyKey = idempotencyKey,
            requestPayload = mapOf("orderKey" to order.key),
        ) {
            cancel(order, CancelEvent(order.key))
        }
    }

    fun cancel(order: Order, event: CancelEvent) {
        val preparation = cancelPreparer.prepare(order)
        if (preparation.alreadyCanceled) {
            return
        }
        val payment = preparation.payment
        val cancelResult = try {
            paymentGatewayProcessor.cancelPayment(
                PaymentGatewayCancel(payment.externalPaymentKey ?: "", "구매자 변심"),
            )
        } catch (e: PaymentGatewayNonRetryableException) {
            cancelPreparer.rollbackPrepare(
                orderKey = order.key,
                previousState = preparation.previousState,
                rewardCoupons = preparation.reservedRewardCoupons,
                restorePaymentState = true,
            )
            throw e
        } catch (e: Exception) {
            cancelPreparer.rollbackPrepare(
                orderKey = order.key,
                previousState = preparation.previousState,
                rewardCoupons = preparation.reservedRewardCoupons,
                restorePaymentState = false,
            )
            throw e
        }
        val externalCancelKey = cancelResult.transactionKey?.takeIf { it.isNotBlank() }
            ?: payment.externalPaymentKey?.takeIf { it.isNotBlank() }
            ?: order.key
        val cancelReason = cancelResult.cancelReason?.takeIf { it.isNotBlank() } ?: "Cancel processed"
        cancelTxHandler.completeCancelTx(
            order = order,
            payment = payment,
            event = event,
            externalCancelKey = externalCancelKey,
            reason = cancelReason,
        )
    }
}
