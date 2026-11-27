package com.coffee.gu.coupon

import com.coffee.gu.BaseEntity
import com.coffee.gu.Principal
import com.coffee.gu.enums.IssuedCouponState
import com.coffee.gu.enums.PrincipalType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint

@Table(
    name = "issued_coupon",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_issued_coupon_issue_key",
            columnNames = ["issueKey"],
        ),
    ],
    indexes = [
        Index(
            name = "idx_issued_coupon_principal_coupon",
            columnList = "principalKey, couponId",
        ),
    ],
)
@Entity
class IssuedCouponEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long = 0,
    val principalKey: String,
    @Enumerated(EnumType.STRING)
    val principalType: PrincipalType,
    val couponId: Long,
    @Enumerated(EnumType.STRING)
    val state: IssuedCouponState,
    @Column(nullable = false, length = 150)
    val issueKey: String,
) : BaseEntity() {

    fun toModel(coupon: Coupon): IssuedCoupon {
        return IssuedCoupon(
            id = id,
            principal = Principal(principalKey, principalType),
            state = state,
            coupon = coupon,
            issueKey = issueKey,
        )
    }

    companion object {
        fun from(issuedCoupon: IssuedCoupon): IssuedCouponEntity = IssuedCouponEntity(
            id = issuedCoupon.id,
            principalKey = issuedCoupon.principal.key,
            principalType = issuedCoupon.principal.type,
            couponId = issuedCoupon.coupon.id,
            state = issuedCoupon.state,
            issueKey = issuedCoupon.issueKey,
        )
    }
}
