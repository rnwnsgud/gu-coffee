package com.coffee.gu.idempotency

import com.coffee.gu.BaseEntity
import com.coffee.gu.enums.IdempotencyStatus
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint

@Entity
@Table(
    name = "api_idempotency",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_api_idempotency_principal_endpoint_key",
            columnNames = ["principal_key", "endpoint", "idempotency_key"],
        ),
    ],
)
class ApiIdempotencyEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long = 0L,
    val principalKey: String,
    val endpoint: String,
    val idempotencyKey: String,
    val requestHash: String,
    @Enumerated(EnumType.STRING)
    var status: IdempotencyStatus,
    @Column(columnDefinition = "TEXT")
    var responseBody: String? = null,
) : BaseEntity() {

    fun toModel(): ApiIdempotencyRecord {
        return ApiIdempotencyRecord(
            id = id,
            principalKey = principalKey,
            endpoint = endpoint,
            idempotencyKey = idempotencyKey,
            requestHash = requestHash,
            status = status,
            responseBody = responseBody,
        )
    }
}
