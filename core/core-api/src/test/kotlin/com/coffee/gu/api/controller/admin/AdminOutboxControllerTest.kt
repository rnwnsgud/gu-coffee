package com.coffee.gu.api.controller.admin

import com.coffee.gu.EventLog
import com.coffee.gu.api.controller.RestDocsTest
import com.coffee.gu.enums.EventLogStatus
import com.coffee.gu.enums.EventLogTarget
import com.coffee.gu.enums.EventType
import com.coffee.gu.event.OutboxAdminService
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.quality.Strictness
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDateTime

@MockitoSettings(strictness = Strictness.LENIENT)
class AdminOutboxControllerTest : RestDocsTest() {

    @Mock
    private lateinit var outboxAdminService: OutboxAdminService

    @InjectMocks
    private lateinit var adminOutboxController: AdminOutboxController

    override val controller: Any
        get() = adminOutboxController

    @Test
    @DisplayName("어드민 Outbox DEAD 이벤트 목록 조회 API")
    fun getDeadEvents() {
        val now = LocalDateTime.of(2026, 12, 14, 10, 0, 0)
        val deadEvent = EventLog(
            eventId = "0S7OUTBOXDEAD01",
            eventType = EventType.CANCEL,
            eventLogTarget = EventLogTarget.INTERNAL,
            payload = """{"orderKey":"ORD-001"}""",
            isPublished = false,
            status = EventLogStatus.DEAD,
            retryCount = 5,
            createdAt = now.minusMinutes(30),
            publishedAt = null,
            lockedUntil = null,
            nextRetryAt = null,
            lastError = "PG 취소 5xx 타임아웃",
        )
        given(outboxAdminService.getEvents(EventLogStatus.DEAD, 50)).willReturn(listOf(deadEvent))

        mockMvc.perform(
            get("/admin/v1/outbox/events")
                .param("status", "DEAD")
                .param("limit", "50"),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("SUCCESS"))
            .andExpect(jsonPath("$.data[0].eventId").value("0S7OUTBOXDEAD01"))
            .andDo(
                document(
                    identifier = "admin-outbox-list",
                    tag = "Admin Operations",
                    summary = "어드민 Outbox 이벤트 상태별 조회 API",
                    snippets = arrayOf(
                        queryParameters(
                            parameterWithName("status").description("조회할 Outbox 상태 (PENDING, PROCESSING, SUCCESS, DEAD)").optional(),
                            parameterWithName("limit").description("최대 조회 건수 (기본값 50, 최대 200)").optional(),
                        ),
                        responseFields(
                            fieldWithPath("status").description("응답 상태"),
                            fieldWithPath("data[].eventId").description("Outbox 이벤트 고유 ID"),
                            fieldWithPath("data[].eventType").description("이벤트 타입 (PAYMENT_APPROVED, STAMP_EARN, CANCEL 등)"),
                            fieldWithPath("data[].status").description("Outbox 상태"),
                            fieldWithPath("data[].isPublished").description("발행 완료 여부"),
                            fieldWithPath("data[].retryCount").description("누적 재시도 횟수"),
                            fieldWithPath("data[].lastError").type(JsonFieldType.STRING).description("마지막 실패 오류 메시지").optional(),
                            fieldWithPath("data[].nextRetryAt").type(JsonFieldType.STRING).description("다음 재시도 예정 시각").optional(),
                            fieldWithPath("data[].lockedUntil").type(JsonFieldType.STRING).description("현재 선점(lease) 만료 시각").optional(),
                            fieldWithPath("data[].createdAt").description("생성 시각"),
                            fieldWithPath("data[].publishedAt").type(JsonFieldType.STRING).description("발행 완료 시각").optional(),
                            fieldWithPath("error").description("에러 정보 (정상 시 null)"),
                        ),
                    ),
                ),
            )
    }

    @Test
    @DisplayName("어드민 Outbox DEAD 이벤트 수동 재처리(Replay) API")
    fun replayEvent() {
        val now = LocalDateTime.of(2026, 12, 14, 10, 5, 0)
        val replayed = EventLog(
            eventId = "0S7OUTBOXDEAD01",
            eventType = EventType.CANCEL,
            eventLogTarget = EventLogTarget.INTERNAL,
            payload = """{"orderKey":"ORD-001"}""",
            isPublished = true,
            status = EventLogStatus.SUCCESS,
            retryCount = 0,
            createdAt = now.minusMinutes(30),
            publishedAt = now,
            lockedUntil = null,
            nextRetryAt = null,
            lastError = null,
        )
        given(outboxAdminService.replay("0S7OUTBOXDEAD01")).willReturn(replayed)

        mockMvc.perform(
            post("/admin/v1/outbox/events/{eventId}/replay", "0S7OUTBOXDEAD01"),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("SUCCESS"))
            .andExpect(jsonPath("$.data.status").value("SUCCESS"))
            .andDo(
                document(
                    identifier = "admin-outbox-replay",
                    tag = "Admin Operations",
                    summary = "어드민 Outbox 실패 이벤트 수동 재처리 API",
                    snippets = arrayOf(
                        pathParameters(
                            parameterWithName("eventId").description("재처리할 Outbox 이벤트 ID"),
                        ),
                        responseFields(
                            fieldWithPath("status").description("응답 상태"),
                            fieldWithPath("data.eventId").description("Outbox 이벤트 고유 ID"),
                            fieldWithPath("data.eventType").description("이벤트 타입"),
                            fieldWithPath("data.status").description("재처리 후 Outbox 상태"),
                            fieldWithPath("data.isPublished").description("발행 완료 여부"),
                            fieldWithPath("data.retryCount").description("재시도 횟수 (초기화됨)"),
                            fieldWithPath("data.lastError").type(JsonFieldType.STRING).description("마지막 오류").optional(),
                            fieldWithPath("data.nextRetryAt").type(JsonFieldType.STRING).description("다음 재시도 예정 시각").optional(),
                            fieldWithPath("data.lockedUntil").type(JsonFieldType.STRING).description("선점 만료 시각").optional(),
                            fieldWithPath("data.createdAt").description("생성 시각"),
                            fieldWithPath("data.publishedAt").type(JsonFieldType.STRING).description("발행 완료 시각").optional(),
                            fieldWithPath("error").description("에러 정보 (정상 시 null)"),
                        ),
                    ),
                ),
            )
    }
}
