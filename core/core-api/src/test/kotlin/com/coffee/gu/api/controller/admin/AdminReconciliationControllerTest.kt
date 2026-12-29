package com.coffee.gu.api.controller.admin

import com.coffee.gu.api.controller.RestDocsTest
import com.coffee.gu.api.controller.admin.request.ResolveReconciliationRequest
import com.coffee.gu.api.controller.admin.request.RunReconciliationRequest
import com.coffee.gu.enums.PaymentState
import com.coffee.gu.enums.ReconciliationResolution
import com.coffee.gu.enums.ReconciliationStatus
import com.coffee.gu.reconciliation.PaymentReconciliation
import com.coffee.gu.reconciliation.PaymentReconciliationService
import com.coffee.gu.reconciliation.PaymentReconciliationSummary
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.quality.Strictness
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.time.LocalDateTime

@MockitoSettings(strictness = Strictness.LENIENT)
class AdminReconciliationControllerTest : RestDocsTest() {

    private val objectMapper = ObjectMapper()

    @Mock
    private lateinit var paymentReconciliationService: PaymentReconciliationService

    @InjectMocks
    private lateinit var adminReconciliationController: AdminReconciliationController

    override val controller: Any
        get() = adminReconciliationController

    @Test
    @DisplayName("어드민 기간 기반 결제 대사 실행 API")
    fun runReconciliation() {
        val from = LocalDateTime.of(2026, 12, 14, 8, 0, 0)
        val to = LocalDateTime.of(2026, 12, 14, 10, 0, 0)
        val discrepancy = PaymentReconciliation(
            id = 1L,
            orderKey = "ORD-REC-100",
            paymentId = 10L,
            externalPaymentKey = "PAY-100",
            internalState = PaymentState.FAILED,
            pgState = "DONE",
            internalAmount = BigDecimal("5000.00"),
            pgAmount = BigDecimal("5000.00"),
            status = ReconciliationStatus.STATE_MISMATCH,
            resolution = ReconciliationResolution.MANUAL_REVIEW_REQUIRED,
            detail = "내부는 FAILED이나 PG는 DONE(미반영 과금 위험) - 수동 검수 필요",
            reconciledAt = to,
            resolvedAt = null,
        )
        given(paymentReconciliationService.runReconciliation(any(), any())).willReturn(
            PaymentReconciliationSummary(
                totalChecked = 10,
                matchedCount = 8,
                autoRecoveredCount = 1,
                manualReviewCount = 1,
                discrepancies = listOf(discrepancy),
            ),
        )

        val request = RunReconciliationRequest(from = from, to = to)

        mockMvc.perform(
            post("/admin/v1/reconciliation/run")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("SUCCESS"))
            .andExpect(jsonPath("$.data.manualReviewCount").value(1))
            .andDo(
                document(
                    identifier = "admin-reconciliation-run",
                    tag = "Admin Operations",
                    summary = "어드민 기간 기반 결제 대사 실행 API",
                    snippets = arrayOf(
                        requestFields(
                            fieldWithPath("from").description("대사 시작 시각 (ISO-8601)"),
                            fieldWithPath("to").description("대사 종료 시각 (ISO-8601)"),
                        ),
                        responseFields(
                            fieldWithPath("status").description("응답 상태"),
                            fieldWithPath("data.totalChecked").description("총 대사 건수"),
                            fieldWithPath("data.matchedCount").description("정상 정합 건수"),
                            fieldWithPath("data.autoRecoveredCount").description("자동 복구 완료 건수"),
                            fieldWithPath("data.manualReviewCount").description("수동 검수 격리 건수"),
                            fieldWithPath("data.discrepancies[].id").description("대사 이력 ID"),
                            fieldWithPath("data.discrepancies[].orderKey").description("주문 키"),
                            fieldWithPath("data.discrepancies[].paymentId").description("결제 ID"),
                            fieldWithPath("data.discrepancies[].externalPaymentKey").type(JsonFieldType.STRING).description("외부 PG 결제 키").optional(),
                            fieldWithPath("data.discrepancies[].internalState").description("내부 결제 상태"),
                            fieldWithPath("data.discrepancies[].pgState").type(JsonFieldType.STRING).description("PG 결제 상태").optional(),
                            fieldWithPath("data.discrepancies[].internalAmount").description("내부 결제 금액"),
                            fieldWithPath("data.discrepancies[].pgAmount").type(JsonFieldType.NUMBER).description("PG 결제 금액").optional(),
                            fieldWithPath("data.discrepancies[].status").description("대사 결과 상태"),
                            fieldWithPath("data.discrepancies[].resolution").description("조치 구분 (AUTO_RECOVERED / MANUAL_REVIEW_REQUIRED)"),
                            fieldWithPath("data.discrepancies[].detail").type(JsonFieldType.STRING).description("상세 사유").optional(),
                            fieldWithPath("data.discrepancies[].reconciledAt").description("대사 실행 시각"),
                            fieldWithPath("data.discrepancies[].resolvedAt").type(JsonFieldType.STRING).description("해소 시각").optional(),
                            fieldWithPath("error").description("에러 정보 (정상 시 null)"),
                        ),
                    ),
                ),
            )
    }

    @Test
    @DisplayName("어드민 수동 검수 대사 목록 조회 API")
    fun getReconciliations() {
        val now = LocalDateTime.of(2026, 12, 14, 10, 0, 0)
        val item = PaymentReconciliation(
            id = 1L,
            orderKey = "ORD-REC-100",
            paymentId = 10L,
            externalPaymentKey = "PAY-100",
            internalState = PaymentState.MANUAL_REVIEW,
            pgState = "DONE",
            internalAmount = BigDecimal("5000.00"),
            pgAmount = BigDecimal("4500.00"),
            status = ReconciliationStatus.AMOUNT_MISMATCH,
            resolution = ReconciliationResolution.MANUAL_REVIEW_REQUIRED,
            detail = "결제 금액 불일치",
            reconciledAt = now,
            resolvedAt = null,
        )
        given(paymentReconciliationService.getByResolution(ReconciliationResolution.MANUAL_REVIEW_REQUIRED, 50))
            .willReturn(listOf(item))

        mockMvc.perform(
            get("/admin/v1/reconciliation")
                .param("resolution", "MANUAL_REVIEW_REQUIRED")
                .param("limit", "50"),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("SUCCESS"))
            .andDo(
                document(
                    identifier = "admin-reconciliation-list",
                    tag = "Admin Operations",
                    summary = "어드민 결제 대사 불일치 목록 조회 API",
                    snippets = arrayOf(
                        queryParameters(
                            parameterWithName("resolution").description("조치 구분 (MANUAL_REVIEW_REQUIRED, AUTO_RECOVERED, MANUALLY_RESOLVED)").optional(),
                            parameterWithName("limit").description("최대 조회 건수 (기본값 50, 최대 200)").optional(),
                        ),
                        responseFields(
                            fieldWithPath("status").description("응답 상태"),
                            fieldWithPath("data[].id").description("대사 이력 ID"),
                            fieldWithPath("data[].orderKey").description("주문 키"),
                            fieldWithPath("data[].paymentId").description("결제 ID"),
                            fieldWithPath("data[].externalPaymentKey").type(JsonFieldType.STRING).description("외부 PG 결제 키").optional(),
                            fieldWithPath("data[].internalState").description("내부 결제 상태"),
                            fieldWithPath("data[].pgState").type(JsonFieldType.STRING).description("PG 결제 상태").optional(),
                            fieldWithPath("data[].internalAmount").description("내부 결제 금액"),
                            fieldWithPath("data[].pgAmount").type(JsonFieldType.NUMBER).description("PG 결제 금액").optional(),
                            fieldWithPath("data[].status").description("대사 결과 상태"),
                            fieldWithPath("data[].resolution").description("조치 구분"),
                            fieldWithPath("data[].detail").type(JsonFieldType.STRING).description("상세 사유").optional(),
                            fieldWithPath("data[].reconciledAt").description("대사 실행 시각"),
                            fieldWithPath("data[].resolvedAt").type(JsonFieldType.STRING).description("해소 시각").optional(),
                            fieldWithPath("error").description("에러 정보 (정상 시 null)"),
                        ),
                    ),
                ),
            )
    }

    @Test
    @DisplayName("어드민 수동 검수 대사 건 해소 처리 API")
    fun resolveManualReview() {
        val now = LocalDateTime.of(2026, 12, 14, 10, 30, 0)
        val resolved = PaymentReconciliation(
            id = 1L,
            orderKey = "ORD-REC-100",
            paymentId = 10L,
            externalPaymentKey = "PAY-100",
            internalState = PaymentState.MANUAL_REVIEW,
            pgState = "DONE",
            internalAmount = BigDecimal("5000.00"),
            pgAmount = BigDecimal("4500.00"),
            status = ReconciliationStatus.AMOUNT_MISMATCH,
            resolution = ReconciliationResolution.MANUALLY_RESOLVED,
            detail = "운영팀 확인 및 PG 부분 환불 완료",
            reconciledAt = now.minusMinutes(30),
            resolvedAt = now,
        )
        given(paymentReconciliationService.resolveManualReview(eq(1L), eq("운영팀 확인 및 PG 부분 환불 완료")))
            .willReturn(resolved)

        mockMvc.perform(
            post("/admin/v1/reconciliation/{reconciliationId}/resolve", 1L)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(ResolveReconciliationRequest("운영팀 확인 및 PG 부분 환불 완료"))),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("SUCCESS"))
            .andExpect(jsonPath("$.data.resolution").value("MANUALLY_RESOLVED"))
            .andDo(
                document(
                    identifier = "admin-reconciliation-resolve",
                    tag = "Admin Operations",
                    summary = "어드민 결제 대사 수동 해소 처리 API",
                    snippets = arrayOf(
                        pathParameters(
                            parameterWithName("reconciliationId").description("해소할 대사 이력 ID"),
                        ),
                        requestFields(
                            fieldWithPath("detail").description("운영자 조치 사유").optional(),
                        ),
                        responseFields(
                            fieldWithPath("status").description("응답 상태"),
                            fieldWithPath("data.id").description("대사 이력 ID"),
                            fieldWithPath("data.orderKey").description("주문 키"),
                            fieldWithPath("data.paymentId").description("결제 ID"),
                            fieldWithPath("data.externalPaymentKey").type(JsonFieldType.STRING).description("외부 PG 결제 키").optional(),
                            fieldWithPath("data.internalState").description("내부 결제 상태"),
                            fieldWithPath("data.pgState").type(JsonFieldType.STRING).description("PG 결제 상태").optional(),
                            fieldWithPath("data.internalAmount").description("내부 결제 금액"),
                            fieldWithPath("data.pgAmount").type(JsonFieldType.NUMBER).description("PG 결제 금액").optional(),
                            fieldWithPath("data.status").description("대사 결과 상태"),
                            fieldWithPath("data.resolution").description("조치 구분 (MANUALLY_RESOLVED)"),
                            fieldWithPath("data.detail").type(JsonFieldType.STRING).description("조치 상세 사유").optional(),
                            fieldWithPath("data.reconciledAt").description("대사 실행 시각"),
                            fieldWithPath("data.resolvedAt").type(JsonFieldType.STRING).description("해소 완료 시각").optional(),
                            fieldWithPath("error").description("에러 정보 (정상 시 null)"),
                        ),
                    ),
                ),
            )
    }
}
