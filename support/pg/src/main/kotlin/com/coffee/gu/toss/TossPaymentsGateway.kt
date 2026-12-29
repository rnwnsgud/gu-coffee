package com.coffee.gu.toss

import com.coffee.gu.*
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException
import org.springframework.web.client.body
import java.nio.charset.StandardCharsets
import java.time.ZoneId
import java.util.Base64

@Component
class TossPaymentsGateway(
    private val restClient: RestClient,
    private val properties: TossPaymentsProperties,
    private val methodMapper: TossPaymentsMethodMapper,
) : PaymentGateway {

    companion object {
        private val log = LoggerFactory.getLogger(TossPaymentsGateway::class.java)
        private val KST = ZoneId.of("Asia/Seoul")
    }

    override fun provider(): PaymentGatewayProvider {
        return PaymentGatewayProvider.TOSS_PAYMENTS
    }

    override fun confirm(confirm: PaymentGatewayConfirm): PGConfirmResult {
        val request = TossPaymentsConfirmRequest(confirm.paymentKey, confirm.orderKey, confirm.amount)
        try {
            val response = restClient.post()
                .uri("${properties.baseUrl}/payments/confirm")
                .header("Authorization", basicAuthorizationHeader(properties.secretKey))
                .header("Idempotency-Key", confirm.paymentKey)
                .header("Content-Type", "application/json")
                .body(request)
                .retrieve()
                .body<Payment>()
                ?: throw PaymentGatewayRetryableException("토스페이먼츠 승인 응답이 비어 있습니다.")

            return PGConfirmResult.success(
                orderId = response.orderId,
                paymentKey = response.paymentKey,
                paymentMethod = methodMapper.map(response),
                approveCode = response.card?.approveNo,
                approvedAt = response.approvedAt?.atZoneSameInstant(KST)?.toLocalDateTime(),
            )
        } catch (e: RestClientResponseException) {
            if (e.statusCode.is4xxClientError) {
                log.warn("토스페이먼츠 승인 4xx 거절: orderKey={}, status={}", confirm.orderKey, e.statusCode.value())
                return PGConfirmResult.fail(request.orderId, request.paymentKey)
            }
            throw PaymentGatewayRetryableException(
                "토스페이먼츠 승인 5xx 오류 (status=${e.statusCode.value()}): ${e.responseBodyAsString}",
                e,
            )
        } catch (e: ResourceAccessException) {
            throw PaymentGatewayRetryableException("토스페이먼츠 승인 네트워크/타임아웃 오류: ${e.message}", e)
        }
    }

    override fun getByOrderKey(orderKey: String): PGPayment {
        try {
            val response = restClient.get()
                .uri("${properties.baseUrl}/payments/orders/$orderKey")
                .header("Authorization", basicAuthorizationHeader(properties.secretKey))
                .retrieve()
                .body<Payment>()
                ?: throw PaymentGatewayRetryableException("토스페이먼츠 조회 응답이 비어 있습니다.")

            val latestCancel = response.cancels?.lastOrNull()
            return PGPayment(
                paymentKey = response.paymentKey,
                orderKey = response.orderId,
                amount = response.totalAmount,
                status = PaymentGatewayStatus.valueOf(response.status.name),
                method = response.method?.let { methodMapper.map(response) },
                approveCode = response.card?.approveNo,
                approvedAt = response.approvedAt?.atZoneSameInstant(KST)?.toLocalDateTime(),
                lastCancelTransactionKey = latestCancel?.transactionKey,
                canceledAmount = latestCancel?.cancelAmount,
            )
        } catch (e: RestClientResponseException) {
            if (e.statusCode.is4xxClientError) {
                throw PaymentGatewayNonRetryableException(
                    statusCode = e.statusCode.value(),
                    message = "토스페이먼츠 결제 조회 4xx 오류 (orderKey=$orderKey): ${e.responseBodyAsString}",
                    cause = e,
                )
            }
            throw PaymentGatewayRetryableException(
                "토스페이먼츠 결제 조회 5xx 오류 (orderKey=$orderKey, status=${e.statusCode.value()})",
                e,
            )
        } catch (e: ResourceAccessException) {
            throw PaymentGatewayRetryableException("토스페이먼츠 결제 조회 네트워크/타임아웃 오류: ${e.message}", e)
        }
    }

    override fun cancel(cancel: PaymentGatewayCancel): PGCancelResult {
        val request = TossPaymentsCancelRequest(cancel.cancelReason)
        try {
            val response = restClient.post()
                .uri("${properties.baseUrl}/payments/${cancel.paymentKey}/cancel")
                .header("Authorization", basicAuthorizationHeader(properties.secretKey))
                .header("Idempotency-Key", cancel.paymentKey)
                .body(request)
                .retrieve()
                .body<Payment>()
                ?: throw PaymentGatewayRetryableException("토스페이먼츠 취소 응답이 비어 있습니다.")

            val latestCancel = response.cancels?.lastOrNull()
            return PGCancelResult(
                transactionKey = latestCancel?.transactionKey ?: response.paymentKey,
                canceledAmount = latestCancel?.cancelAmount ?: response.totalAmount,
                cancelReason = latestCancel?.cancelReason ?: cancel.cancelReason,
                canceledAt = latestCancel?.canceledAt?.atZoneSameInstant(KST)?.toLocalDateTime(),
            )
        } catch (e: RestClientResponseException) {
            if (e.statusCode.is4xxClientError) {
                log.warn("토스페이먼츠 취소 4xx 거절: paymentKey={}, status={}", cancel.paymentKey, e.statusCode.value())
                throw PaymentGatewayNonRetryableException(
                    statusCode = e.statusCode.value(),
                    message = "토스페이먼츠 취소 4xx 오류 (paymentKey=${cancel.paymentKey}): ${e.responseBodyAsString}",
                    cause = e,
                )
            }
            throw PaymentGatewayRetryableException(
                "토스페이먼츠 취소 5xx 오류 (paymentKey=${cancel.paymentKey}, status=${e.statusCode.value()})",
                e,
            )
        } catch (e: ResourceAccessException) {
            throw PaymentGatewayRetryableException("토스페이먼츠 취소 네트워크/타임아웃 오류: ${e.message}", e)
        }
    }

    private fun basicAuthorizationHeader(secretKey: String): String {
        val credential = "$secretKey:"
        val encodedCredential = Base64.getEncoder()
            .encodeToString(credential.toByteArray(StandardCharsets.UTF_8))
        return "Basic $encodedCredential"
    }
}
