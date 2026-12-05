package com.pl.platform.reconciliation.infrastructure.persistence

import com.pl.platform.reconciliation.application.port.ReconciliationRepository
import com.pl.platform.reconciliation.domain.Reconciliation
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Repository
class JpaReconciliationRepository(
    private val repository: SpringDataReconciliationRepository,
) : ReconciliationRepository {
    /**
     * SELECT ... FOR UPDATE locks only a row that exists. When the payment and the settlement of a new delivery
     * arrive at the same time, both would find nothing and both would insert - one would fail on the unique
     * delivery_id and live only thanks to the Kafka retry. The advisory lock first makes the second one wait until
     * the first commits; then it finds the row and updates it.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    override fun findByDeliveryIdForUpdate(deliveryId: UUID): Reconciliation? {
        repository.lockDelivery(deliveryId)
        return repository.findByDeliveryIdForUpdate(deliveryId)?.toDomain()
    }

    // The unique delivery_id stays as the last line of defence; with the lock above it is not hit in normal work.
    override fun create(reconciliation: Reconciliation) {
        repository.saveAndFlush(ReconciliationJpaEntity.fromDomain(reconciliation))
    }

    override fun update(reconciliation: Reconciliation) {
        val entity =
            repository.findById(reconciliation.id.value).orElseThrow {
                IllegalStateException("Reconciliation ${reconciliation.id.value} not found")
            }
        entity.updateFrom(reconciliation)
        repository.save(entity)
    }
}
