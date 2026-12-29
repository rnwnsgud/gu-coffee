package com.coffee.gu.api.controller.v1

import com.coffee.gu.Principal
import com.coffee.gu.api.controller.RestDocsTest
import com.coffee.gu.api.controller.v1.request.CancelRequest
import com.coffee.gu.cancel.CancelService
import com.coffee.gu.enums.OrderState
import com.coffee.gu.order.Order
import com.coffee.gu.order.OrderService
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.eq
import org.mockito.kotlin.verify
import org.mockito.quality.Strictness
import org.springframework.http.MediaType
import org.springframework.restdocs.headers.HeaderDocumentation.headerWithName
import org.springframework.restdocs.headers.HeaderDocumentation.requestHeaders
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal

@MockitoSettings(strictness = Strictness.LENIENT)
class CancelControllerTest : RestDocsTest() {

    private val objectMapper = ObjectMapper()

    @Mock
    private lateinit var cancelService: CancelService

    @Mock
    private lateinit var orderService: OrderService

    @InjectMocks
    private lateinit var cancelController: CancelController

    override val controller: Any
        get() = cancelController

    @Test
    @DisplayName("주문 및 결제 취소 API (Idempotency-Key 지원)")
    fun cancelOrder() {
        val principal = Principal.user("1")
        val order = Order(
            key = "0S6DXFAGW286R",
            name = "아메리카노 1잔",
            principal = principal,
            storeId = 1L,
            totalPrice = BigDecimal("4500.00"),
            state = OrderState.PAID,
            lines = emptyList(),
        )
        given(orderService.getOrder("0S6DXFAGW286R")).willReturn(order)

        mockMvc.perform(
            post("/v1/cancel")
                .header("Gu-Coffee-com.coffee.gu.Principal-Id", "U1")
                .header("Gu-Coffee-com.coffee.gu.Principal-Type", "USER")
                .header("Idempotency-Key", "CANCEL-IDEMP-001")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(CancelRequest("0S6DXFAGW286R"))),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("SUCCESS"))
            .andDo(
                document(
                    identifier = "order-cancel",
                    tag = "Order",
                    summary = "주문 및 결제 취소 API",
                    snippets = arrayOf(
                        requestHeaders(
                            headerWithName("Gu-Coffee-com.coffee.gu.Principal-Id").description("사용자 식별자 (예: U1)"),
                            headerWithName("Gu-Coffee-com.coffee.gu.Principal-Type").description("사용자 타입 (USER/GUEST)"),
                            headerWithName("Idempotency-Key").description("중복 취소 방지를 위한 클라이언트 멱등 키 (선택)").optional(),
                        ),
                        requestFields(
                            fieldWithPath("orderKey").description("취소할 주문 고유 키"),
                        ),
                        responseFields(
                            fieldWithPath("status").description("응답 상태"),
                            fieldWithPath("data").description("응답 데이터 (정상 시 null)").optional(),
                            fieldWithPath("error").description("에러 정보 (정상 시 null)"),
                        ),
                    ),
                ),
            )

        verify(cancelService).cancel(eq(order), eq("CANCEL-IDEMP-001"))
    }
}
