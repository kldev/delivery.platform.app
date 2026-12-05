package com.pl.platform.delivery.infrastructure.persistence

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import java.util.UUID

interface SpringDataDriverRepository : JpaRepository<DriverJpaEntity, UUID> {
    fun existsByPhoneNumber(phoneNumber: String): Boolean

    fun existsByEmail(email: String): Boolean

    // Only ACTIVE drivers: an INACTIVE or SUSPENDED one must not get a delivery (index idx_drivers_status).
    @Query("SELECT id FROM drivers WHERE status = 'ACTIVE' ORDER BY random() LIMIT 1", nativeQuery = true)
    fun findRandomId(): UUID?
}
