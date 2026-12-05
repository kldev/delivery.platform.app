package com.pl.platform.settlement.infrastructure.messaging.outbox

import com.pl.platform.common.messaging.OutboxMessage
import com.pl.platform.common.messaging.OutboxMessageId
import com.pl.platform.common.messaging.OutboxStatus
import com.pl.platform.common.messaging.event.Event
import com.pl.platform.common.messaging.port.OutboxRepository
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.*

@Component
class JpaOutboxRepository(
    private val repository: SpringDataOutboxRepository,
    private val entityManager: EntityManager,
    private val jsonMapper: JsonMapper,
    private val clock: Clock,
) : OutboxRepository {

    /**
     * MANDATORY: the event must go in the same transaction as the business change, or the outbox is not atomic.
     * Without a caller's transaction this fails at once instead of opening its own one silently.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    override fun save(event: Event) {
        val now = Instant.now(clock)

        val entity = OutboxMessageJpaEntity(
            id = UUID.randomUUID(),
            eventId =    event.eventId,
            aggregateId = event.aggregateId,
            module = event.module,
            eventType = event.eventType,
            payload = jsonMapper.writeValueAsString(event),
            status = OutboxStatus.PENDING,
            attempts = 0,
            nextAttemptAt = now,
            occurredAt = event.occurredAt,
            createdAt = now,
            publishedAt = null,
            lastError = null,
            lockedUntil = null
        )

        // persist, not repository.save: save() of an entity with an assigned id is a merge (an extra SELECT).
        entityManager.persist(entity)
    }

    @Transactional
    override fun findPending(
        limit: Int,
        now: Instant
    ): List<OutboxMessage> {
        return repository.claimPending(
            now = now,
            limit = limit,
            lockedUntil = now.plus(CLAIM_LOCK)
        ).map { it.toDomain() }
    }

    @Transactional
    override fun markPublished(
        id: OutboxMessageId,
        publishedAt: Instant
    ) {
        repository.markPublished(
            id = id.value,
            publishedAt = publishedAt
        )
    }

    @Transactional
    override fun markFailed(
        id: OutboxMessageId,
        nextAttemptAt: Instant,
        error: String
    ) {
        repository.markFailed(
            id = id.value,
            nextAttemptAt = nextAttemptAt,
            error = error.take(4000)
        )
    }

    @Transactional
    override fun markDead(id: OutboxMessageId, error: String) {
        repository.markDead(id = id.value, error = error)
    }

    private fun OutboxMessageJpaEntity.toDomain() =
        OutboxMessage(
            id = OutboxMessageId(id),
            aggregateId = aggregateId,
            eventType = eventType,
            module = module,
            payload = payload,
            status = status,
            attempts = attempts,
            nextAttemptAt = nextAttemptAt,
            occurredAt = occurredAt,
            createdAt = createdAt,
            publishedAt = publishedAt,
            lastError = lastError,
            lockedUntil = lockedUntil,
            eventId = eventId
        )

    companion object {
        /** How long a claimed batch is reserved for this instance; longer than the Kafka send timeout. */
        val CLAIM_LOCK: Duration = Duration.ofSeconds(60)
    }
}
