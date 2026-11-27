package com.coffee.gu.coupon

import com.coffee.gu.CoreException
import com.coffee.gu.ErrorType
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
    val isUsable: Boolean
        get() = state == IssuedCouponState.DOWNLOADED

    val isUsed: Boolean
        get() = state == IssuedCouponState.USED

    fun getExpiredAt(): LocalDateTime = coupon.expiredAt

    fun use() {
        if (!isUsable) {
            throw CoreException(ErrorType.INVALID_REQUEST, "사용 가능한 상태의 쿠폰이 아닙니다.")
        }
        this.state = IssuedCouponState.USED
    }

    fun prepareCancel() {
        if (isUsed) {
            throw CoreException(ErrorType.INVALID_REQUEST, "이미 사용된 리워드 쿠폰이 있어 주문을 취소할 수 없습니다.")
        }
        if (this.state == IssuedCouponState.DOWNLOADED) {
            this.state = IssuedCouponState.PENDING_CANCEL
        }
    }

    fun releaseCancelPreparation() {
        if (this.state == IssuedCouponState.PENDING_CANCEL) {
            this.state = IssuedCouponState.DOWNLOADED
        }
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
