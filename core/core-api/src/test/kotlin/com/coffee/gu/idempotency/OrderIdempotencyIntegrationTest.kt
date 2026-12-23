package com.coffee.gu.idempotency

import com.coffee.gu.CoreException
import com.coffee.gu.ErrorType
import com.coffee.gu.Principal
import com.coffee.gu.enums.OrderChannel
import com.coffee.gu.order.NewOrder
import com.coffee.gu.order.NewOrderLine
import com.coffee.gu.order.OrderRepository
import com.coffee.gu.order.OrderService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.annotation.DirtiesContext
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class OrderIdempotencyIntegrationTest {

    @Autowired
    private lateinit var orderService: OrderService

    @Autowired
    private lateinit var orderRepository: OrderRepository

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.update("DELETE FROM api_idempotency")
        jdbcTemplate.update("DELETE FROM order_line")
        jdbcTemplate.update("DELETE FROM \"order\"")
        jdbcTemplate.update(
            """
            INSERT INTO menu (id, name, type, cost_price, sales_price, entity_status, created_at, updated_at)
            SELECT 101, '아메리카노', 'DRINK', 1000.00, 4500.00, 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
            WHERE NOT EXISTS (SELECT 1 FROM menu WHERE id = 101)
            """.trimIndent(),
        )
    }

    @Test
    @DisplayName("동일 Idempotency-Key로 주문 생성을 재시도하면 중복 주문을 생성하지 않고 최초 orderKey를 반환한다")
    fun createOrder_WithSameIdempotencyKey_ShouldReturnSameOrderKey() {
        val principal = Principal.user("U-IDEMP-1")
        val newOrder = NewOrder(
            principal = principal,
            storeId = 1L,
            lines = listOf(NewOrderLine(menuId = 101L, quantity = 1L)),
            channel = OrderChannel.APP,
        )

        val firstOrderKey = orderService.create(newOrder, "IDEMP-ORDER-001")
        val secondOrderKey = orderService.create(newOrder, "IDEMP-ORDER-001")

        assertThat(secondOrderKey).isEqualTo(firstOrderKey)
        val orders = orderRepository.getByPrincipalKey(principal.key)
        assertThat(orders).hasSize(1)
        assertThat(orders.first().key).isEqualTo(firstOrderKey)
    }

    @Test
    @DisplayName("동일 Idempotency-Key로 수량이 다른 주문을 재전송하면 IDEMPOTENCY_KEY_CONFLICT 예외가 발생한다")
    fun createOrder_WithSameIdempotencyKeyAndDifferentPayload_ShouldThrowConflict() {
        val principal = Principal.user("U-IDEMP-2")
        val firstOrder = NewOrder(
            principal = principal,
            storeId = 1L,
            lines = listOf(NewOrderLine(menuId = 101L, quantity = 1L)),
            channel = OrderChannel.APP,
        )
        val differentOrder = NewOrder(
            principal = principal,
            storeId = 1L,
            lines = listOf(NewOrderLine(menuId = 101L, quantity = 2L)),
            channel = OrderChannel.APP,
        )

        orderService.create(firstOrder, "IDEMP-ORDER-002")

        assertThatThrownBy {
            orderService.create(differentOrder, "IDEMP-ORDER-002")
        }.isInstanceOf(CoreException::class.java)
            .extracting("errorType")
            .isEqualTo(ErrorType.IDEMPOTENCY_KEY_CONFLICT)
    }

    @Test
    @DisplayName("Idempotency-Key 길이가 100자를 초과하면 400 INVALID_REQUEST 예외가 발생한다")
    fun createOrder_WithOversizedIdempotencyKey_ShouldThrowInvalidRequest() {
        val principal = Principal.user("U-IDEMP-3")
        val newOrder = NewOrder(
            principal = principal,
            storeId = 1L,
            lines = listOf(NewOrderLine(menuId = 101L, quantity = 1L)),
            channel = OrderChannel.APP,
        )

        assertThatThrownBy {
            orderService.create(newOrder, "K".repeat(101))
        }.isInstanceOf(CoreException::class.java)
            .extracting("errorType")
            .isEqualTo(ErrorType.INVALID_REQUEST)
    }

    @Test
    @DisplayName("동일 Idempotency-Key로 다중 스레드가 동시에 주문 생성을 요청해도 주문은 정확히 1건만 생성된다")
    fun createOrder_ConcurrentRequestsWithSameIdempotencyKey_ShouldCreateOnlyOneOrder() {
        val principal = Principal.user("U-IDEMP-CONC")
        val newOrder = NewOrder(
            principal = principal,
            storeId = 1L,
            lines = listOf(NewOrderLine(menuId = 101L, quantity = 1L)),
            channel = OrderChannel.APP,
        )
        val threadCount = 8
        val executor = Executors.newFixedThreadPool(threadCount)
        val readyLatch = CountDownLatch(threadCount)
        val startLatch = CountDownLatch(1)
        val doneLatch = CountDownLatch(threadCount)
        val orderKeys = CopyOnWriteArrayList<String>()
        val unexpectedErrors = CopyOnWriteArrayList<Throwable>()

        try {
            repeat(threadCount) {
                executor.submit {
                    readyLatch.countDown()
                    try {
                        startLatch.await(10, TimeUnit.SECONDS)
                        orderKeys.add(orderService.create(newOrder, "IDEMP-CONC-001"))
                    } catch (e: CoreException) {
                        if (e.errorType != ErrorType.IDEMPOTENCY_REQUEST_IN_PROGRESS) {
                            unexpectedErrors.add(e)
                        }
                    } catch (t: Throwable) {
                        unexpectedErrors.add(t)
                    } finally {
                        doneLatch.countDown()
                    }
                }
            }
            assertThat(readyLatch.await(10, TimeUnit.SECONDS)).isTrue()
            startLatch.countDown()
            assertThat(doneLatch.await(30, TimeUnit.SECONDS)).isTrue()
        } finally {
            executor.shutdownNow()
        }

        assertThat(unexpectedErrors).isEmpty()
        assertThat(orderKeys).isNotEmpty()
        assertThat(orderKeys.toSet()).hasSize(1)

        val orders = orderRepository.getByPrincipalKey(principal.key)
        assertThat(orders).hasSize(1)
        assertThat(orders.first().key).isEqualTo(orderKeys.first())
    }
}
