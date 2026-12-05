package com.pl.platform.settlement.infrastructure.messaging.inbox

import com.pl.platform.settlement.application.port.ProcessedEvents
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Instant
import java.util.UUID

@Component
class JpaProcessedEvents(
    private val repository: SpringDataProcessedEventRepository,
    private val clock: Clock,
) : ProcessedEvents {
    override fun tryMarkProcessed(
        eventId: UUID,
        eventType: String,
    ): Boolean = repository.insertIfAbsent(eventId, eventType, Instant.now(clock)) == 1
}
