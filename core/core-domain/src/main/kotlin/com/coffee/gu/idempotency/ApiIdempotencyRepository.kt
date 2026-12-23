package com.coffee.gu.idempotency

interface ApiIdempotencyRepository {
    fun saveIfAbsent(record: ApiIdempotencyRecord): Boolean
    fun find(principalKey: String, endpoint: String, idempotencyKey: String): ApiIdempotencyRecord?
    fun markCompleted(principalKey: String, endpoint: String, idempotencyKey: String, responseBody: String)
    fun deleteProcessing(principalKey: String, endpoint: String, idempotencyKey: String)
}
