package com.coffee.gu.payment

import java.time.LocalDateTime

interface PaymentRepository {
    fun findByOrderKey(orderKey: String): Payment
    fun save(payment: Payment): Payment
    fun findByIdWithLock(id: Long): Payment
    fun findByOrderKeyWithLock(orderKey: String): Payment
    fun claimPendingPayments(limit: Int): List<Payment>
    fun findByUpdatedAtBetween(from: LocalDateTime, to: LocalDateTime): List<Payment>
}
