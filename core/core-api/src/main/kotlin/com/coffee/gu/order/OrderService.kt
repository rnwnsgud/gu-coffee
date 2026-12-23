package com.coffee.gu.order

import com.coffee.gu.Principal
import com.coffee.gu.enums.OrderState
import com.coffee.gu.idempotency.ApiIdempotencyHandler
import com.coffee.gu.menu.LimitedMenuStockManager
import com.coffee.gu.menu.MenuFinder
import org.springframework.stereotype.Service

@Service
class OrderService(
    private val orderManager: OrderManager,
    private val orderReader: OrderReader,
    private val menuFinder: MenuFinder,
    private val limitedMenuStockManager: LimitedMenuStockManager,
    private val recipeStockValidator: RecipeStockValidator,
    private val apiIdempotencyHandler: ApiIdempotencyHandler,
) : ExternalOrderCreator {

    companion object {
        private const val ENDPOINT_CREATE_ORDER = "POST:/v1/orders"
    }

    override fun create(newOrder: NewOrder): String {
        return createInternal(newOrder)
    }

    fun create(newOrder: NewOrder, idempotencyKey: String?): String {
        val fingerprint = mapOf(
            "storeId" to newOrder.storeId,
            "channel" to newOrder.channel.name,
            "items" to newOrder.toMenuQuantityMap().toSortedMap(),
        )
        return apiIdempotencyHandler.execute(
            principalKey = newOrder.principal.key,
            endpoint = ENDPOINT_CREATE_ORDER,
            idempotencyKey = idempotencyKey,
            requestPayload = fingerprint,
            responseType = String::class.java,
        ) {
            createInternal(newOrder)
        }
    }

    private fun createInternal(newOrder: NewOrder): String {
        recipeStockValidator.validateAvailability(newOrder.storeId, newOrder.menuIds)
        val menus = menuFinder.findAllByIdIn(newOrder.menuIds.toList())
        val orderMenus = OrderMenus.from(menus, newOrder.menuIds)
        val orderKey = Order.generateKey()
        val menuQuantities = newOrder.toMenuQuantityMap()
        limitedMenuStockManager.reserveIfLimited(
            orderKey = orderKey,
            principalKey = newOrder.principal.key,
            menuQuantities = menuQuantities,
        )
        return try {
            orderManager.create(newOrder, orderMenus, orderKey)
        } catch (e: Exception) {
            limitedMenuStockManager.releaseIfLimited(
                orderKey = orderKey,
                principalKey = newOrder.principal.key,
                menuQuantities = menuQuantities,
                restoreDbSoldQuantity = false,
            )
            throw e
        }
    }

    fun getPaidOrders(principal: Principal): List<OrderSummary> {
        return orderReader.findByPrincipal(principal)
            .filter { order -> order.state == OrderState.PAID }
            .map { OrderSummary(it.key, it.name, principal, it.totalPrice, it.state) }
    }

    fun getOrder(orderKey: String, state: OrderState): Order {
        return orderReader.getByOrderKey(orderKey, state)
    }

    fun getOrder(orderKey: String): Order {
        return orderReader.getByOrderKey(orderKey)
    }
}
