package com.coffee.gu.coupon

import com.coffee.gu.Principal
import com.coffee.gu.enums.IssuedCouponState
import java.time.LocalDateTime

class IssuedCoupon(
    val id: Long = 0,
    val principal: Principal,
    var state: IssuedCouponState,
    val coupon: Coupon,
    val issueKey: String = singleIssueKey(principal, coupon),
) {
    val isUsed: Boolean
        get() = state == IssuedCouponState.USED

    fun getExpiredAt(): LocalDateTime = coupon.expiredAt

    fun use() {
        this.state = IssuedCouponState.USED
    }

    fun revert() {
        this.state = IssuedCouponState.DOWNLOADED
    }

    fun cancel() {
        this.state = IssuedCouponState.CANCELED
    }

    companion object {
        fun singleIssueKey(principal: Principal, coupon: Coupon): String {
            return "SINGLE:${coupon.id}:${principal.key}"
        }

        fun stampRewardIssueKey(eventId: String, sequence: Int): String {
            return "STAMP_REWARD:$eventId:$sequence"
        }

        fun download(principal: Principal, coupon: Coupon): IssuedCoupon {
            return IssuedCoupon(
                id = 0,
                principal = principal,
                state = IssuedCouponState.DOWNLOADED,
                coupon = coupon,
                issueKey = singleIssueKey(principal, coupon),
            )
        }

        fun issueReward(principal: Principal, coupon: Coupon, eventId: String, sequence: Int): IssuedCoupon {
            return IssuedCoupon(
                id = 0,
                principal = principal,
                state = IssuedCouponState.DOWNLOADED,
                coupon = coupon,
                issueKey = stampRewardIssueKey(eventId, sequence),
            )
        }
    }
}
