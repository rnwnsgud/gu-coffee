package com.coffee.gu.idempotency

import com.coffee.gu.CoreException
import com.coffee.gu.ErrorType
import com.coffee.gu.enums.IdempotencyStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import tools.jackson.databind.json.JsonMapper

class ApiIdempotencyHandlerTest {

    private val apiIdempotencyRepository: ApiIdempotencyRepository = mock()
    private val jsonMapper = JsonMapper.builder().build()
    private val handler = ApiIdempotencyHandler(apiIdempotencyRepository, jsonMapper)

    @Test
    @DisplayName("Idempotency-Key가 없으면 멱등 저장소를 거치지 않고 즉시 action을 실행한다")
    fun execute_WhenKeyIsNull_ShouldRunActionDirectly() {
        val result = handler.execute(
            principalKey = "U1",
            endpoint = "POST:/v1/orders",
            idempotencyKey = null,
            requestPayload = mapOf("menuId" to 1L),
            responseType = String::class.java,
        ) { "ORD-1" }

        assertThat(result).isEqualTo("ORD-1")
        verify(apiIdempotencyRepository, never()).saveIfAbsent(any())
    }

    @Test
    @DisplayName("동일 Idempotency-Key + 동일 요청으로 재호출 시 COMPLETED 캐시 결과를 반환하고 action을 재실행하지 않는다")
    fun execute_WhenAlreadyCompletedWithSameHash_ShouldReturnCachedResponse() {
        val payload = mapOf("storeId" to 1L, "items" to mapOf(1L to 2L))
        val serializedPayload = jsonMapper.writeValueAsString(payload)
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(serializedPayload.toByteArray())
            .joinToString("") { "%02x".format(it) }

        given(apiIdempotencyRepository.find("U1", "POST:/v1/orders", "KEY-1")).willReturn(
            ApiIdempotencyRecord(
                id = 1L,
                principalKey = "U1",
                endpoint = "POST:/v1/orders",
                idempotencyKey = "KEY-1",
                requestHash = digest,
                status = IdempotencyStatus.COMPLETED,
                responseBody = jsonMapper.writeValueAsString("ORD-CACHED"),
            ),
        )

        var actionInvoked = false
        val result = handler.execute(
            principalKey = "U1",
            endpoint = "POST:/v1/orders",
            idempotencyKey = "KEY-1",
            requestPayload = payload,
            responseType = String::class.java,
        ) {
            actionInvoked = true
            "ORD-NEW"
        }

        assertThat(result).isEqualTo("ORD-CACHED")
        assertThat(actionInvoked).isFalse()
        verify(apiIdempotencyRepository, never()).saveIfAbsent(any())
    }

    @Test
    @DisplayName("동일 Idempotency-Key로 서로 다른 요청 페이로드를 보내면 IDEMPOTENCY_KEY_CONFLICT(409) 예외를 던진다")
    fun execute_WhenSameKeyDifferentPayload_ShouldThrowConflict() {
        given(apiIdempotencyRepository.find("U1", "POST:/v1/orders", "KEY-CONFLICT")).willReturn(
            ApiIdempotencyRecord(
                id = 1L,
                principalKey = "U1",
                endpoint = "POST:/v1/orders",
                idempotencyKey = "KEY-CONFLICT",
                requestHash = "different-hash",
                status = IdempotencyStatus.COMPLETED,
                responseBody = "\"ORD-1\"",
            ),
        )

        assertThatThrownBy {
            handler.execute(
                principalKey = "U1",
                endpoint = "POST:/v1/orders",
                idempotencyKey = "KEY-CONFLICT",
                requestPayload = mapOf("storeId" to 2L),
                responseType = String::class.java,
            ) { "ORD-2" }
        }.isInstanceOf(CoreException::class.java)
            .extracting("errorType")
            .isEqualTo(ErrorType.IDEMPOTENCY_KEY_CONFLICT)

        verify(apiIdempotencyRepository, never()).saveIfAbsent(any())
    }

    @Test
    @DisplayName("동시 경합으로 saveIfAbsent가 false를 반환하고 선행 요청이 PROCESSING 중이면 409 IDEMPOTENCY_REQUEST_IN_PROGRESS를 던진다")
    fun execute_WhenConcurrentRaceFailsSaveIfAbsent_ShouldThrowInProgress() {
        val payload = mapOf("storeId" to 1L)
        val serializedPayload = jsonMapper.writeValueAsString(payload)
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(serializedPayload.toByteArray())
            .joinToString("") { "%02x".format(it) }

        given(apiIdempotencyRepository.find("U1", "POST:/v1/orders", "KEY-RACE")).willReturn(
            null,
            ApiIdempotencyRecord(
                id = 1L,
                principalKey = "U1",
                endpoint = "POST:/v1/orders",
                idempotencyKey = "KEY-RACE",
                requestHash = digest,
                status = IdempotencyStatus.PROCESSING,
                responseBody = null,
            ),
        )
        given(apiIdempotencyRepository.saveIfAbsent(any())).willReturn(false)

        assertThatThrownBy {
            handler.execute(
                principalKey = "U1",
                endpoint = "POST:/v1/orders",
                idempotencyKey = "KEY-RACE",
                requestPayload = payload,
                responseType = String::class.java,
            ) { "ORD-RACE" }
        }.isInstanceOf(CoreException::class.java)
            .extracting("errorType")
            .isEqualTo(ErrorType.IDEMPOTENCY_REQUEST_IN_PROGRESS)
    }

    @Test
    @DisplayName("Idempotency-Key 길이가 100자를 초과하면 저장소 접근 전에 INVALID_REQUEST(400) 예외를 던진다")
    fun execute_WhenKeyExceedsMaxLength_ShouldThrowInvalidRequest() {
        val oversizedKey = "K".repeat(ApiIdempotencyHandler.MAX_IDEMPOTENCY_KEY_LENGTH + 1)

        assertThatThrownBy {
            handler.execute(
                principalKey = "U1",
                endpoint = "POST:/v1/orders",
                idempotencyKey = oversizedKey,
                requestPayload = mapOf("storeId" to 1L),
                responseType = String::class.java,
            ) { "ORD-1" }
        }.isInstanceOf(CoreException::class.java)
            .extracting("errorType")
            .isEqualTo(ErrorType.INVALID_REQUEST)

        verify(apiIdempotencyRepository, never()).find(any(), any(), any())
        verify(apiIdempotencyRepository, never()).saveIfAbsent(any())
    }

    @Test
    @DisplayName("action 실행 중 예외가 발생하면 PROCESSING 레코드를 삭제해 클라이언트가 재시도할 수 있도록 한다")
    fun execute_WhenActionFails_ShouldDeleteProcessingRecord() {
        given(apiIdempotencyRepository.saveIfAbsent(any())).willReturn(true)

        assertThatThrownBy {
            handler.execute(
                principalKey = "U1",
                endpoint = "POST:/v1/orders",
                idempotencyKey = "KEY-FAIL",
                requestPayload = mapOf("storeId" to 1L),
                responseType = String::class.java,
            ) {
                throw IllegalStateException("일시적 DB 오류")
            }
        }.isInstanceOf(IllegalStateException::class.java)

        verify(apiIdempotencyRepository).deleteProcessing(eq("U1"), eq("POST:/v1/orders"), eq("KEY-FAIL"))
        verify(apiIdempotencyRepository, never()).markCompleted(any(), any(), any(), any())
    }
}
