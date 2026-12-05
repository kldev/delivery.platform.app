package com.pl.platform.delivery.infrastructure.persistence

import com.pl.platform.delivery.application.port.DeliveryRepository
import com.pl.platform.delivery.domain.Delivery
import com.pl.platform.delivery.domain.DeliveryId
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

@Repository
class JpaDeliveryRepository(
    private val repository: SpringDataDeliveryRepository,
    private val clock: Clock,
) : DeliveryRepository {

    override fun findById(id: DeliveryId): Delivery? =
        repository.findById(id.value)
            .map(DeliveryJpaEntity::toDomain)
            .orElse(null)

    override fun create(delivery: Delivery) {
        repository.save(DeliveryJpaEntity.create(delivery, Instant.now(clock)))
    }

    /**
     * In the handler's transaction findById returns the entity already loaded by the handler (first-level cache),
     * with the version read then. No save(): Hibernate writes the change at commit (dirty checking), as
     * "UPDATE ... WHERE id = ? AND version = ?" - a concurrent change of the same delivery ends in
     * ObjectOptimisticLockingFailureException instead of a lost update. MANDATORY: outside a transaction the
     * change would be lost silently, so it fails at once.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    override fun update(delivery: Delivery) {
        val entity =
            repository.findById(delivery.id.value)
                .orElseThrow { IllegalStateException("Delivery ${delivery.id.value} not found") }

        entity.updateFrom(delivery, Instant.now(clock))
    }
}
