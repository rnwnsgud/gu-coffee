package com.coffee.gu.payment

import com.coffee.gu.CoreException
import com.coffee.gu.ErrorType
import com.coffee.gu.Principal
import com.coffee.gu.enums.OrderState
import com.coffee.gu.order.Order
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal

@SpringBootTest
class PaymentManagerCreatePaymentTest {

    @Autowired
    private lateinit var paymentManager: PaymentManager

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.update("DELETE FROM payment WHERE order_key LIKE 'ORDER-DUP-PAY-%'")
    }

    @Test
    @DisplayName("동일한 orderKey로 결제를 중복 생성하면 409 PAYMENT_ALREADY_EXISTS 예외를 반환한다")
    fun createPaymentThrowsConflictWhenDuplicateOrderKey() {
        val order = Order(
            key = "ORDER-DUP-PAY-1",
            name = "아메리카노 1잔",
            principal = Principal.user("U1"),
            storeId = 1L,
            totalPrice = BigDecimal.valueOf(4500),
            state = OrderState.CREATED,
            lines = emptyList(),
        )
        val discount = PaymentDiscount.of(emptyList(), null, order.totalPrice)

        val paymentId = paymentManager.createPayment(order, discount)
        assertThat(paymentId).isPositive()

        assertThatThrownBy { paymentManager.createPayment(order, discount) }
            .isInstanceOf(CoreException::class.java)
            .extracting("errorType")
            .isEqualTo(ErrorType.PAYMENT_ALREADY_EXISTS)
    }
}
