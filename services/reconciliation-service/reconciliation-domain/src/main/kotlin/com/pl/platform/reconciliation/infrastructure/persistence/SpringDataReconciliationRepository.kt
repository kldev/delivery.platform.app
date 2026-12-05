package com.pl.platform.reconciliation.infrastructure.persistence

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

interface SpringDataReconciliationRepository : JpaRepository<ReconciliationJpaEntity, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM ReconciliationJpaEntity r WHERE r.deliveryId = :deliveryId")
    fun findByDeliveryIdForUpdate(deliveryId: UUID): ReconciliationJpaEntity?

    /**
     * Transaction-level advisory lock on the delivery, released at commit or rollback. Unlike FOR UPDATE it works
     * before the row exists, so the first payment and the first settlement of one delivery are serialized.
     */
    // The function returns void, which JPA cannot read; the outer SELECT turns it into one integer.
    @Query(
        value = """
            SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended(CAST(:deliveryId AS text), 0))) AS locked
        """,
        nativeQuery = true,
    )
    fun lockDelivery(@Param("deliveryId") deliveryId: UUID): Int
}
