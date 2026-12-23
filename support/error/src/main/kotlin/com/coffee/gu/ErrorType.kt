package com.coffee.gu

enum class ErrorType(
    val status: Int,
    val code: ErrorCode,
    val message: String,
    val errorLogLevel: ErrorLogLevel
) {
    DEFAULT_ERROR(500, ErrorCode.E500, "알 수 없는 오류가 발생했습니다. 잠시 후 다시 시도해주세요.", ErrorLogLevel.ERROR),
    SYSTEM_LOGIC_ERROR(500, ErrorCode.E500, "시스템 내부 로직 오류가 발생했습니다.", ErrorLogLevel.ERROR),
    INVALID_REQUEST(400, ErrorCode.E400, "요청이 올바르지 않습니다.", ErrorLogLevel.INFO),
    UNAUTHORIZED(401, ErrorCode.E401, "인증된 사용자가 아닙니다.", ErrorLogLevel.INFO),
    FORBIDDEN(403, ErrorCode.E403, "접근 권한이 없습니다.", ErrorLogLevel.INFO),
    NOT_FOUND_DATA(404, ErrorCode.E404, "해당 데이터를 찾을 수 없습니다.", ErrorLogLevel.ERROR),

    // 주문
    ORDER_ALREADY_PAID(400, ErrorCode.E1000, "이미 결제가 완료된 주문입니다.", ErrorLogLevel.INFO),

    // 결제
    PAYMENT_INVALID_STATE(400, ErrorCode.E2000, "결제 상태가 유효하지 않습니다.", ErrorLogLevel.INFO),
    PAYMENT_AMOUNT_MISMATCH(400, ErrorCode.E2001, "결제 금액이 일치하지 않습니다.", ErrorLogLevel.INFO),
    PAYMENT_INVALID_AMOUNT(400, ErrorCode.E2002, "결제 금액이 0보다 작을 수 없습니다.", ErrorLogLevel.INFO),
    PAYMENT_FAIL(502, ErrorCode.E2003, "결제 실패했습니다. 잠시 후 다시 시도해주세요.", ErrorLogLevel.WARN),
    PAYMENT_ALREADY_EXISTS(409, ErrorCode.E2004, "이미 결제가 생성된 주문입니다.", ErrorLogLevel.INFO),

    // 메뉴
    MENU_MISMATCH_IN_ORDER(400, ErrorCode.E3000, "요청한 상품 정보와 일치하지 않습니다.", ErrorLogLevel.INFO),
    LIMITED_MENU_SOLD_OUT(409, ErrorCode.E3001, "선착순 한정 수량이 모두 소진되었습니다.", ErrorLogLevel.INFO),
    LIMITED_MENU_ALREADY_PURCHASED(400, ErrorCode.E3002, "선착순 한정 상품은 품목별 1인당 1일 1회만 구매할 수 있습니다.", ErrorLogLevel.INFO),
    LIMITED_MENU_RESERVATION_EXPIRED(408, ErrorCode.E3003, "재고 선점 유효 시간이 만료되어 결제가 차단되었습니다. 다시 주문해주세요.", ErrorLogLevel.INFO),
    LIMITED_MENU_OVERSOLD_AUTO_CANCELED(409, ErrorCode.E3004, "선점 시간 만료로 재고가 소진되어 승인된 결제가 자동 취소(환불)되었습니다.", ErrorLogLevel.WARN),
    LIMITED_MENU_EXCEED_MAX_PURCHASE_QUANTITY(400, ErrorCode.E3006, "선착순 한정 상품은 품목별 1인당 최대 1개까지만 구매할 수 있습니다.", ErrorLogLevel.INFO),
    MENU_INGREDIENT_OUT_OF_STOCK(409, ErrorCode.E3007, "재료가 소진되어 주문할 수 없는 메뉴가 포함되어 있습니다.", ErrorLogLevel.INFO),

    // 쿠폰
    COUPON_NOT_FOUND_OR_EXPIRED(400, ErrorCode.E4000, "쿠폰을 찾을 수 없거나 만료되었습니다.", ErrorLogLevel.INFO),
    COUPON_ALREADY_DOWNLOADED(400, ErrorCode.E4001, "이미 다운로드한 쿠폰입니다.", ErrorLogLevel.INFO),
    COUPON_LOCK_ACQUISITION_FAILED(429, ErrorCode.E4002, "쿠폰 발급 요청이 몰려 처리에 실패했습니다. 잠시 후 다시 시도해주세요.", ErrorLogLevel.WARN),
    LIMITED_COUPON_SOLD_OUT(409, ErrorCode.E4003, "선착순 쿠폰이 모두 소진되었습니다.", ErrorLogLevel.INFO),

    // 발행 쿠폰
    ISSUED_COUPON_INVALID(400, ErrorCode.E5000, "사용할 수 없는 쿠폰입니다.", ErrorLogLevel.INFO),

    // 멱등성
    IDEMPOTENCY_KEY_CONFLICT(409, ErrorCode.E6000, "동일한 Idempotency-Key로 서로 다른 요청을 보낼 수 없습니다.", ErrorLogLevel.INFO),
    IDEMPOTENCY_REQUEST_IN_PROGRESS(409, ErrorCode.E6001, "동일한 Idempotency-Key 요청이 이미 처리 중입니다.", ErrorLogLevel.INFO);
}
