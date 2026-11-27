package com.coffee.gu.stamp

import com.coffee.gu.EventLogRepository
import com.coffee.gu.Principal
import com.coffee.gu.StampEarnEvent
import com.coffee.gu.coupon.Coupon
import com.coffee.gu.coupon.IssuedCoupon
import com.coffee.gu.coupon.IssuedCouponRepository
import com.coffee.gu.enums.CouponType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.time.LocalDateTime

@SpringBootTest
class StampRewardMultiIssueIntegrationTest {

    @Autowired
    private lateinit var stampRewardManager: StampRewardManager

    @Autowired
    private lateinit var stampRepository: StampRepository

    @Autowired
    private lateinit var issuedCouponRepository: IssuedCouponRepository

    @Autowired
    private lateinit var eventLogRepository: EventLogRepository

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private val principal = Principal.user("U-STAMP-MULTI")

    @BeforeEach
    fun setUp() {
        jdbcTemplate.update("DELETE FROM stamp_coupon_usage")
        jdbcTemplate.update("DELETE FROM stamp_history WHERE principal_key = ?", principal.key)
        jdbcTemplate.update("DELETE FROM stamp WHERE principal_key = ?", principal.key)
        jdbcTemplate.update("DELETE FROM issued_coupon WHERE principal_key = ?", principal.key)
    }

    @Test
    @DisplayName("스탬프 20개를 한 번에 전환하면 동일 coupon_id의 리워드 쿠폰 2장이 유니크 충돌 없이 발급된다")
    fun issueTwoRewardCouponsAtOnceFor20Stamps() {
        val expiredAt = LocalDateTime.now().plusDays(30)
        stampRepository.saveAll(List(20) { Stamp.create(principal, "ORDER-MULTI-20", expiredAt) })

        val event = StampEarnEvent(principal, 1L, "강남점")
        eventLogRepository.saveIfNotExists(event)

        stampRewardManager.stampToCouponWithIdempotency(event)

        val issuedCount = jdbcTemplate.queryForObject(
            "SELECT count(*) FROM issued_coupon WHERE principal_key = ? AND coupon_id = ?",
            Int::class.java,
            principal.key,
            Coupon.REWARD_COUPON_MASTER_ID,
        )
        val usageCount = jdbcTemplate.queryForObject(
            "SELECT count(*) FROM stamp_coupon_usage",
            Int::class.java,
        )
        assertThat(issuedCount).isEqualTo(2)
        assertThat(usageCount).isEqualTo(20)
        assertThat(stampRepository.countAvailableStamps(principal.key, LocalDateTime.now())).isEqualTo(0L)
    }

    @Test
    @DisplayName("스탬프 10개 달성으로 리워드 쿠폰을 1장 받은 뒤 다시 10개를 모으면 2회차 리워드 쿠폰도 정상 발급된다")
    fun issueRewardCouponAcrossMultipleRounds() {
        val expiredAt = LocalDateTime.now().plusDays(30)

        // 1회차: 10개 적립 및 리워드 전환
        stampRepository.saveAll(List(10) { Stamp.create(principal, "ORDER-ROUND-1", expiredAt) })
        val event1 = StampEarnEvent(principal, 1L, "강남점")
        eventLogRepository.saveIfNotExists(event1)
        stampRewardManager.stampToCouponWithIdempotency(event1)

        // 2회차: 추가 10개 적립 및 리워드 전환
        stampRepository.saveAll(List(10) { Stamp.create(principal, "ORDER-ROUND-2", expiredAt) })
        val event2 = StampEarnEvent(principal, 1L, "강남점")
        eventLogRepository.saveIfNotExists(event2)
        stampRewardManager.stampToCouponWithIdempotency(event2)

        val issuedCount = jdbcTemplate.queryForObject(
            "SELECT count(*) FROM issued_coupon WHERE principal_key = ? AND coupon_id = ?",
            Int::class.java,
            principal.key,
            Coupon.REWARD_COUPON_MASTER_ID,
        )
        assertThat(issuedCount).isEqualTo(2)
    }

    @Test
    @DisplayName("1인 1매 다운로드 쿠폰은 동일 principal과 couponId로 중복 저장 시 uk_issued_coupon_issue_key로 DB 차단된다")
    fun singleDownloadCouponStillBlockedByIssueKeyUniqueConstraint() {
        val promoCoupon = Coupon(
            id = 999L,
            name = "1인 1매 프로모션 쿠폰",
            type = CouponType.FIXED_AMOUNT,
            discount = BigDecimal("1000"),
            expiredAt = LocalDateTime.now().plusDays(7),
        )

        issuedCouponRepository.save(IssuedCoupon.download(principal, promoCoupon))

        assertThatThrownBy {
            issuedCouponRepository.save(IssuedCoupon.download(principal, promoCoupon))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }
}
