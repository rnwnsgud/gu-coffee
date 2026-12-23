package com.coffee.gu.reconciliation

import org.springframework.data.jpa.repository.JpaRepository

interface PaymentReconciliationJpaRepository : JpaRepository<PaymentReconciliationEntity, Long>
