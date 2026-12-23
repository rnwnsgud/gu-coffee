package com.coffee.gu.idempotency

import com.coffee.gu.enums.IdempotencyStatus
import com.coffee.gu.idempotency.QApiIdempotencyEntity.apiIdempotencyEntity
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

@Repository
class ApiIdempotencyRepositoryImpl(
    private val apiIdempotencyJpaRepository: ApiIdempotencyJpaRepository,
    private val jpaQueryFactory: JPAQueryFactory,
) : ApiIdempotencyRepository {

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    override fun saveIfAbsent(record: ApiIdempotencyRecord): Boolean {
        val now = LocalDateTime.now()
        return apiIdempotencyJpaRepository.insertIgnore(
            principalKey = record.principalKey,
            endpoint = record.endpoint,
            idempotencyKey = record.idempotencyKey,
            requestHash = record.requestHash,
            status = record.status.name,
            now = now,
        ) > 0
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    override fun find(principalKey: String, endpoint: String, idempotencyKey: String): ApiIdempotencyRecord? {
        return apiIdempotencyJpaRepository
            .findByPrincipalKeyAndEndpointAndIdempotencyKey(principalKey, endpoint, idempotencyKey)
            ?.toModel()
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    override fun markCompleted(principalKey: String, endpoint: String, idempotencyKey: String, responseBody: String) {
        jpaQueryFactory
            .update(apiIdempotencyEntity)
            .set(apiIdempotencyEntity.status, IdempotencyStatus.COMPLETED)
            .set(apiIdempotencyEntity.responseBody, responseBody)
            .set(apiIdempotencyEntity.updatedAt, LocalDateTime.now())
            .where(
                apiIdempotencyEntity.principalKey.eq(principalKey),
                apiIdempotencyEntity.endpoint.eq(endpoint),
                apiIdempotencyEntity.idempotencyKey.eq(idempotencyKey),
            )
            .execute()
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    override fun deleteProcessing(principalKey: String, endpoint: String, idempotencyKey: String) {
        jpaQueryFactory
            .delete(apiIdempotencyEntity)
            .where(
                apiIdempotencyEntity.principalKey.eq(principalKey),
                apiIdempotencyEntity.endpoint.eq(endpoint),
                apiIdempotencyEntity.idempotencyKey.eq(idempotencyKey),
                apiIdempotencyEntity.status.eq(IdempotencyStatus.PROCESSING),
            )
            .execute()
    }
}
