package com.coffee.gu.toss

import com.coffee.gu.PaymentGatewayCancel
import com.coffee.gu.PaymentGatewayNonRetryableException
import com.coffee.gu.PaymentGatewayRetryableException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import java.math.BigDecimal

class TossPaymentsGatewayTest {

    private fun createGateway(): Pair<TossPaymentsGateway, MockRestServiceServer> {
        val builder = RestClient.builder()
        val server = MockRestServiceServer.bindTo(builder).build()
        val properties = TossPaymentsProperties(baseUrl = "https://api.tosspayments.com/v1", secretKey = "test_sk")
        val gateway = TossPaymentsGateway(builder.build(), properties, TossPaymentsMethodMapper())
        return gateway to server
    }

    @Test
    @DisplayName("cancel 성공 시 cancels 배열의 마지막 transactionKey와 cancelAmount를 PGCancelResult에 매핑한다")
    fun cancel_ShouldExtractTransactionKeyAndAmountFromCancels() {
        val (gateway, server) = createGateway()
        val responseJson = """
            {
              "paymentKey": "pk-123",
              "orderId": "ORD-123",
              "status": "CANCELED",
              "totalAmount": 5000,
              "cancels": [
                {
                  "cancelAmount": 5000,
                  "cancelReason": "구매자 변심",
                  "transactionKey": "tx-cancel-999",
                  "canceledAt": "2026-12-14T10:00:00+09:00"
                }
              ]
            }
        """.trimIndent()

        server.expect(requestTo("https://api.tosspayments.com/v1/payments/pk-123/cancel"))
            .andExpect(method(HttpMethod.POST))
            .andRespond(withSuccess(responseJson, MediaType.APPLICATION_JSON))

        val result = gateway.cancel(PaymentGatewayCancel("pk-123", "구매자 변심"))

        assertThat(result.transactionKey).isEqualTo("tx-cancel-999")
        assertThat(result.canceledAmount).isEqualByComparingTo(BigDecimal("5000"))
        assertThat(result.cancelReason).isEqualTo("구매자 변심")
        assertThat(result.canceledAt).isNotNull()
        server.verify()
    }

    @Test
    @DisplayName("cancel 4xx 응답은 PaymentGatewayNonRetryableException으로 변환한다")
    fun cancel_4xx_ShouldThrowNonRetryableException() {
        val (gateway, server) = createGateway()
        server.expect(requestTo("https://api.tosspayments.com/v1/payments/pk-400/cancel"))
            .andExpect(method(HttpMethod.POST))
            .andRespond(withStatus(HttpStatus.BAD_REQUEST).body("""{"code":"ALREADY_CANCELED_PAYMENT"}"""))

        assertThatThrownBy {
            gateway.cancel(PaymentGatewayCancel("pk-400", "취소"))
        }.isInstanceOf(PaymentGatewayNonRetryableException::class.java)
            .extracting("statusCode")
            .isEqualTo(400)
        server.verify()
    }

    @Test
    @DisplayName("cancel 5xx 응답은 PaymentGatewayRetryableException으로 변환한다")
    fun cancel_5xx_ShouldThrowRetryableException() {
        val (gateway, server) = createGateway()
        server.expect(requestTo("https://api.tosspayments.com/v1/payments/pk-500/cancel"))
            .andExpect(method(HttpMethod.POST))
            .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR).body("server error"))

        assertThatThrownBy {
            gateway.cancel(PaymentGatewayCancel("pk-500", "취소"))
        }.isInstanceOf(PaymentGatewayRetryableException::class.java)
        server.verify()
    }
}
