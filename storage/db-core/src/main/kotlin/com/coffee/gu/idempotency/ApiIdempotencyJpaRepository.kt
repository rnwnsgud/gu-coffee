package com.coffee.gu.idempotency

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDateTime

interface ApiIdempotencyJpaRepository : JpaRepository<ApiIdempotencyEntity, Long> {
    fun findByPrincipalKeyAndEndpointAndIdempotencyKey(
        principalKey: String,
        endpoint: String,
        idempotencyKey: String,
    ): ApiIdempotencyEntity?

    @Modifying
    @Query(
        value = """
            INSERT IGNORE INTO api_idempotency (
                principal_key, endpoint, idempotency_key, request_hash,
                status, entity_status, created_at, updated_at
            ) VALUES (
                :principalKey, :endpoint, :idempotencyKey, :requestHash,
                :status, 'ACTIVE', :now, :now
            )
        """,
        nativeQuery = true,
    )
    fun insertIgnore(
        @Param("principalKey") principalKey: String,
        @Param("endpoint") endpoint: String,
        @Param("idempotencyKey") idempotencyKey: String,
        @Param("requestHash") requestHash: String,
        @Param("status") status: String,
        @Param("now") now: LocalDateTime,
    ): Int
}
