package com.coffee.gu.idempotency

import com.coffee.gu.CoreException
import com.coffee.gu.ErrorType
import com.coffee.gu.enums.IdempotencyStatus
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

@Component
class ApiIdempotencyHandler(
    private val apiIdempotencyRepository: ApiIdempotencyRepository,
    private val jsonMapper: JsonMapper,
) {
    companion object {
        const val IDEMPOTENCY_KEY_HEADER = "Idempotency-Key"
        const val MAX_IDEMPOTENCY_KEY_LENGTH = 100
        private const val UNIT_RESPONSE_MARKER = "OK"
    }

    fun <T : Any> execute(
        principalKey: String,
        endpoint: String,
        idempotencyKey: String?,
        requestPayload: Any,
        responseType: Class<T>,
        action: () -> T,
    ): T {
        val normalizedKey = idempotencyKey?.trim()
        if (normalizedKey.isNullOrEmpty()) {
            return action()
        }
        if (normalizedKey.length > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw CoreException(
                ErrorType.INVALID_REQUEST,
                "$IDEMPOTENCY_KEY_HEADER 길이는 ${MAX_IDEMPOTENCY_KEY_LENGTH}자를 초과할 수 없습니다.",
            )
        }

        val requestHash = sha256Hex(jsonMapper.writeValueAsString(requestPayload))
        val preExisting = apiIdempotencyRepository.find(principalKey, endpoint, normalizedKey)
        if (preExisting != null) {
            return resolveExisting(preExisting, requestHash, responseType)
        }

        val reserved = apiIdempotencyRepository.saveIfAbsent(
            ApiIdempotencyRecord(
                principalKey = principalKey,
                endpoint = endpoint,
                idempotencyKey = normalizedKey,
                requestHash = requestHash,
                status = IdempotencyStatus.PROCESSING,
            ),
        )

        if (!reserved) {
            val existing = apiIdempotencyRepository.find(principalKey, endpoint, normalizedKey)
                ?: throw CoreException(ErrorType.IDEMPOTENCY_REQUEST_IN_PROGRESS)
            return resolveExisting(existing, requestHash, responseType)
        }

        return try {
            val result = action()
            val serialized = jsonMapper.writeValueAsString(result)
            apiIdempotencyRepository.markCompleted(principalKey, endpoint, normalizedKey, serialized)
            result
        } catch (e: Exception) {
            apiIdempotencyRepository.deleteProcessing(principalKey, endpoint, normalizedKey)
            throw e
        }
    }

    private fun <T : Any> resolveExisting(
        existing: ApiIdempotencyRecord,
        requestHash: String,
        responseType: Class<T>,
    ): T {
        if (existing.requestHash != requestHash) {
            throw CoreException(ErrorType.IDEMPOTENCY_KEY_CONFLICT)
        }
        if (!existing.isCompleted || existing.responseBody == null) {
            throw CoreException(ErrorType.IDEMPOTENCY_REQUEST_IN_PROGRESS)
        }
        return jsonMapper.readValue(existing.responseBody, responseType)
    }

    fun executeUnit(
        principalKey: String,
        endpoint: String,
        idempotencyKey: String?,
        requestPayload: Any,
        action: () -> Unit,
    ) {
        execute(
            principalKey = principalKey,
            endpoint = endpoint,
            idempotencyKey = idempotencyKey,
            requestPayload = requestPayload,
            responseType = String::class.java,
        ) {
            action()
            UNIT_RESPONSE_MARKER
        }
    }

    private fun sha256Hex(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
