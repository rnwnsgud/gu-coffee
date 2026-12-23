package com.coffee.gu

class PaymentGatewayRetryableException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

class PaymentGatewayNonRetryableException(
    val statusCode: Int,
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)
