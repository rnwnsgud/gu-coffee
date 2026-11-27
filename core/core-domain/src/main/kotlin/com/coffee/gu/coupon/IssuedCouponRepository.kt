package com.coffee.gu.coupon

interface IssuedCouponRepository {
    fun save(issuedCoupon: IssuedCoupon): IssuedCoupon
    fun saveAll(issuedCoupons: List<IssuedCoupon>): List<IssuedCoupon>
    fun findAllByPrincipalKey(principalKey: String): List<IssuedCoupon>
    fun existsByPrincipalKeyAndCouponId(principalKey: String, couponId: Long): Boolean
    fun findByIdWithLock(issuedCouponId: Long): IssuedCoupon
    fun findAllByIdInWithLock(issuedCouponIds: List<Long>): List<IssuedCoupon>
}
