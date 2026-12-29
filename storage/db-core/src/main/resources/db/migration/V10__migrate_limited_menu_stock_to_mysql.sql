-- V10: 한정 메뉴 재고 예약 시스템 Redis -> MySQL 단일 트랜잭션 전환 (행 쪼개기 + SKIP LOCKED + 원장 일원화)

-- 1. 실물 단위 재고 풀 (가용 재고 단위만 유지, 복합 PK로 InnoDB 클러스터드 인덱스 단일 락)
CREATE TABLE IF NOT EXISTS limited_menu_stock_unit (
    menu_id BIGINT NOT NULL,
    unit_seq INT NOT NULL,
    PRIMARY KEY (menu_id, unit_seq)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 2. 한정 메뉴 예약 및 확정 원장
CREATE TABLE IF NOT EXISTS limited_menu_reservation (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_key VARCHAR(100) NOT NULL,
    menu_id BIGINT NOT NULL,
    principal_key VARCHAR(100) NOT NULL,
    quantity INT NOT NULL,
    unit_seqs TEXT NOT NULL,
    status VARCHAR(20) NOT NULL,
    purchase_date DATE NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    confirmed_at DATETIME(6) NULL,
    released_at DATETIME(6) NULL,
    entity_status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT uk_limited_menu_reservation_order_menu UNIQUE (order_key, menu_id),
    INDEX idx_lmr_menu_status_expires (menu_id, status, expires_at),
    INDEX idx_lmr_status_expires (status, expires_at),
    INDEX idx_lmr_menu_principal_date_status (menu_id, principal_key, purchase_date, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 3. 당일 1인 1주문 구매 제한 테이블 (취소·만료 시 해당 purchase_date 행 삭제로 재구매 허용)
CREATE TABLE IF NOT EXISTS limited_menu_daily_purchase (
    menu_id BIGINT NOT NULL,
    principal_key VARCHAR(100) NOT NULL,
    purchase_date DATE NOT NULL,
    order_key VARCHAR(100) NOT NULL,
    PRIMARY KEY (menu_id, principal_key, purchase_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 4. 기존 limited_menu 행의 잔여 수량(total_quantity - sold_quantity)을 단위 재고 풀로 백필
INSERT IGNORE INTO limited_menu_stock_unit (menu_id, unit_seq)
WITH RECURSIVE seq(menu_id, unit_seq, max_seq) AS (
    SELECT menu_id, sold_quantity + 1, total_quantity
    FROM limited_menu
    WHERE total_quantity > sold_quantity
    UNION ALL
    SELECT menu_id, unit_seq + 1, max_seq
    FROM seq
    WHERE unit_seq < max_seq
)
SELECT menu_id, unit_seq FROM seq;

-- 5. 원장 일원화: 단일 행 락 병목 원인인 sold_quantity 컬럼 제거
ALTER TABLE limited_menu DROP COLUMN sold_quantity;
