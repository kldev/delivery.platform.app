package com.pl.platform.delivery.infrastructure.persistence

import com.pl.platform.delivery.domain.DeliveryId
import com.pl.platform.delivery.testing.BaseIntegrationTest
import com.pl.platform.delivery.testing.DeliveryDatabaseFixture
import com.pl.platform.delivery.testing.DeliveryStateFixture
import com.pl.platform.delivery.testing.DriverDatabaseFixture
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.orm.ObjectOptimisticLockingFailureException
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID

/** The version column of deliveries: no lost update when two changes of one delivery overlap. */
class DeliveryVersionTest : BaseIntegrationTest() {
    @Autowired
    lateinit var repository: JpaDeliveryRepository

    @Autowired
    lateinit var deliveries: DeliveryDatabaseFixture

    @Autowired
    lateinit var drivers: DriverDatabaseFixture

    @Autowired
    lateinit var state: DeliveryStateFixture

    @Autowired
    lateinit var transactionManager: PlatformTransactionManager

    private val tx by lazy { TransactionTemplate(transactionManager) }
    private val newTx by lazy {
        TransactionTemplate(transactionManager).apply {
            propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
        }
    }

    @BeforeEach
    fun clean() = cleanDatabase()

    @Test
    fun `a new delivery starts at version 0 and every change moves it`() {
        val id = confirmedDelivery()
        val driverId = drivers.create()

        tx.executeWithoutResult {
            val delivery = repository.findById(DeliveryId(id))!!
            delivery.assign(driverId)
            repository.update(delivery)
        }

        // created (0), changeStatus by the fixture (1), assign (2)
        assertThat(versionOf(id)).isEqualTo(2)
    }

    @Test
    fun `a change based on a stale read fails instead of overwriting the other change`() {
        val id = confirmedDelivery()
        val driverId = drivers.create()

        assertThatThrownBy {
            tx.executeWithoutResult {
                val stale = repository.findById(DeliveryId(id))!! // CONFIRMED, version read now

                // Meanwhile another transaction assigns a driver and commits (payment.paid from Kafka).
                newTx.executeWithoutResult {
                    val fresh = repository.findById(DeliveryId(id))!!
                    fresh.assign(driverId)
                    repository.update(fresh)
                }

                // payment.declined for the same delivery: allowed from the stale CONFIRMED - the rule sees old data
                stale.declinePayment()
                repository.update(stale)
            }
        }.isInstanceOf(ObjectOptimisticLockingFailureException::class.java)

        // Before: the last write won and the delivery ended CANCELLED with a driver assigned.
        assertThat(state.statusOf(id)).isEqualTo("ASSIGNED")
        assertThat(state.driverOf(id)).isEqualTo(driverId)
    }

    @Test
    fun `an update outside a transaction fails at once instead of being lost`() {
        val id = confirmedDelivery()
        val delivery = repository.findById(DeliveryId(id))!!
        delivery.declinePayment()

        assertThatThrownBy { repository.update(delivery) }
            .isInstanceOf(IllegalTransactionStateException::class.java)
        assertThat(state.statusOf(id)).isEqualTo("CONFIRMED")
    }

    private fun confirmedDelivery(): UUID =
        deliveries.create().also { deliveries.changeStatus(it, DeliveryStatusJpa.CONFIRMED) }

    private fun versionOf(id: UUID): Long =
        jdbcTemplate.queryForObject("SELECT version FROM deliveries WHERE id = ?", Long::class.java, id)!!
}
