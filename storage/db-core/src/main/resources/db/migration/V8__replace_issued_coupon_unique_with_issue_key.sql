-- V8: issued_coupon 전역 (principal_key, coupon_id) 유니크 제약을 정책별 issue_key 유니크 제약으로 분리
-- 1인 1매 프로모션/선착순 쿠폰: SINGLE:{coupon_id}:{principal_key}
-- 반복 발급 가능한 스탬프 리워드 쿠폰: STAMP_REWARD:{event_id}:{sequence}

ALTER TABLE issued_coupon
    ADD COLUMN issue_key VARCHAR(150) NULL;

UPDATE issued_coupon
SET issue_key = CONCAT('SINGLE:', coupon_id, ':', principal_key)
WHERE issue_key IS NULL;

ALTER TABLE issued_coupon
    MODIFY COLUMN issue_key VARCHAR(150) NOT NULL;

ALTER TABLE issued_coupon
    DROP INDEX uk_issued_coupon_principal_coupon;

CREATE UNIQUE INDEX uk_issued_coupon_issue_key ON issued_coupon (issue_key);

CREATE INDEX idx_issued_coupon_principal_coupon ON issued_coupon (principal_key, coupon_id);
