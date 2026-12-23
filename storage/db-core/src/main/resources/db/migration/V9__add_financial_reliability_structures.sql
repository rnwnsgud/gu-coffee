-- V9: Outbox 다중 인스턴스 클레임/백오프 컬럼, 결제 대사(payment_reconciliation) 및 API 멱등성(api_idempotency) 테이블 추가

ALTER TABLE event_log ADD COLUMN locked_until DATETIME(6) NULL;
ALTER TABLE event_log ADD COLUMN next_retry_at DATETIME(6) NULL;
ALTER TABLE event_log ADD COLUMN last_error VARCHAR(500) NULL;
CREATE INDEX idx_event_claim ON event_log (event_log_target, status, next_retry_at, locked_until, created_at);

CREATE TABLE IF NOT EXISTS payment_reconciliation (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_key VARCHAR(100) NOT NULL,
    payment_id BIGINT NOT NULL,
    external_payment_key VARCHAR(100) NULL,
    internal_state VARCHAR(30) NOT NULL,
    pg_state VARCHAR(30) NULL,
    internal_amount DECIMAL(19, 2) NOT NULL,
    pg_amount DECIMAL(19, 2) NULL,
    status VARCHAR(30) NOT NULL,
    resolution VARCHAR(30) NOT NULL,
    detail VARCHAR(500) NULL,
    reconciled_at DATETIME(6) NOT NULL,
    resolved_at DATETIME(6) NULL,
    entity_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    INDEX idx_reconciliation_resolution_at (resolution, reconciled_at),
    INDEX idx_reconciliation_order_key (order_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS api_idempotency (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    principal_key VARCHAR(100) NOT NULL,
    endpoint VARCHAR(100) NOT NULL,
    idempotency_key VARCHAR(100) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    status VARCHAR(20) NOT NULL,
    response_body TEXT NULL,
    entity_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT uk_api_idempotency_principal_endpoint_key UNIQUE (principal_key, endpoint, idempotency_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
