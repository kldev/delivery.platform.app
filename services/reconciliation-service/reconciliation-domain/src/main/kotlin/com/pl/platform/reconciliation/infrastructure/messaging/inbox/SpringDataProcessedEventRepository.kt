package com.pl.platform.reconciliation.infrastructure.messaging.inbox

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

interface SpringDataProcessedEventRepository : JpaRepository<ProcessedEventJpaEntity, UUID> {
    /** 1 = recorded now, 0 = already there. Needs the caller's transaction (@Modifying). */
    @Modifying
    @Query(
        value = """
            INSERT INTO processed_events (event_id, event_type, processed_at)
            VALUES (:eventId, :eventType, :processedAt)
            ON CONFLICT (event_id) DO NOTHING
        """,
        nativeQuery = true,
    )
    fun insertIfAbsent(
        @Param("eventId") eventId: UUID,
        @Param("eventType") eventType: String,
        @Param("processedAt") processedAt: Instant,
    ): Int
}
