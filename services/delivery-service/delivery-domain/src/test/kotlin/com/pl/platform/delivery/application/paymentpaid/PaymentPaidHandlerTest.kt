package com.pl.platform.delivery.application.paymentpaid

import com.pl.platform.delivery.domain.DeliveryId
import com.pl.platform.delivery.infrastructure.persistence.DeliveryStatusJpa
import com.pl.platform.delivery.testing.BaseIntegrationTest
import com.pl.platform.delivery.testing.DeliveryDatabaseFixture
import com.pl.platform.delivery.testing.DeliveryStateFixture
import com.pl.platform.delivery.testing.DriverDatabaseFixture
import com.pl.platform.delivery.domain.InvalidTransitionException
import com.pl.platform.delivery.domain.RuleViolationException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PaymentPaidHandlerTest : BaseIntegrationTest() {
    @Autowired
    lateinit var handler: PaymentPaidHandler

    @Autowired
    lateinit var deliveries: DeliveryDatabaseFixture

    @Autowired
    lateinit var drivers: DriverDatabaseFixture

    @Autowired
    lateinit var state: DeliveryStateFixture

    @Autowired
    lateinit var transactionTemplate: TransactionTemplate

    @BeforeEach
    fun clean() {
        cleanDatabase() // the driver is picked at random from all drivers
    }

    @Test
    fun `a paid delivery gets a driver and the event is marked as processed`() {
        val id = confirmedDelivery()
        val driverId = drivers.create()
        val command = PaymentPaidCommand(UUID.randomUUID(), "payment.paid", DeliveryId(id))

        handler.handle(command)

        assertThat(state.statusOf(id)).isEqualTo("ASSIGNED")
        assertThat(state.driverOf(id)).isEqualTo(driverId)
        assertThat(state.outboxEventTypes(id)).containsExactly("delivery.assigned")
        assertThat(state.isProcessed(command.eventId)).isTrue()
    }

    @Test
    fun `the same event delivered twice is applied once`() {
        val id = confirmedDelivery()
        drivers.create()
        val command = PaymentPaidCommand(UUID.randomUUID(), "payment.paid", DeliveryId(id))

        handler.handle(command)
        handler.handle(command)

        assertThat(state.outboxEventTypes(id)).containsExactly("delivery.assigned")
    }

    @Test
    fun `a failed event is not marked as processed, so a redelivery can apply it`() {
        val id = deliveries.create() // CREATED, so assign is not allowed
        drivers.create()
        val command = PaymentPaidCommand(UUID.randomUUID(), "payment.paid", DeliveryId(id))

        assertThatThrownBy { handler.handle(command) }.isInstanceOf(InvalidTransitionException::class.java)

        assertThat(state.isProcessed(command.eventId)).isFalse()
        assertThat(state.outboxEventTypes(id)).isEmpty()
    }

    @Test
    fun `the same event handled twice at the same time is applied once, the copy waits and skips`() {
        val id = confirmedDelivery()
        drivers.create()
        val command = PaymentPaidCommand(UUID.randomUUID(), "payment.paid", DeliveryId(id))
        val firstInside = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            // First copy: handled, but its transaction is held open before the commit.
            val first =
                pool.submit {
                    transactionTemplate.executeWithoutResult {
                        handler.handle(command)
                        firstInside.countDown()
                        releaseFirst.await(10, TimeUnit.SECONDS)
                    }
                }
            assertThat(firstInside.await(10, TimeUnit.SECONDS)).isTrue()

            // Second copy (a Kafka redelivery after a rebalance): blocks on the inbox key, does no work yet.
            val second = pool.submit { handler.handle(command) }
            Thread.sleep(500)
            assertThat(second.isDone).isFalse()

            releaseFirst.countDown()
            first.get(10, TimeUnit.SECONDS)
            second.get(10, TimeUnit.SECONDS) // no exception: it found the event recorded and skipped it

            // Before: both copies passed the "already processed?" check and did the work; one failed at commit.
            assertThat(state.outboxEventTypes(id)).containsExactly("delivery.assigned")
            assertThat(state.statusOf(id)).isEqualTo("ASSIGNED")
        } finally {
            releaseFirst.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun `only an active driver gets the delivery`() {
        val id = confirmedDelivery()
        val suspended = drivers.create()
        val inactive = drivers.create()
        val active = drivers.create()
        setDriverStatus(suspended, "SUSPENDED")
        setDriverStatus(inactive, "INACTIVE")

        handler.handle(PaymentPaidCommand(UUID.randomUUID(), "payment.paid", DeliveryId(id)))

        assertThat(state.driverOf(id)).isEqualTo(active)
    }

    @Test
    fun `with no active driver the event fails and stays unprocessed`() {
        val id = confirmedDelivery()
        setDriverStatus(drivers.create(), "SUSPENDED")
        val command = PaymentPaidCommand(UUID.randomUUID(), "payment.paid", DeliveryId(id))

        // Before: the suspended driver was assigned.
        assertThatThrownBy { handler.handle(command) }
            .isInstanceOf(RuleViolationException::class.java)
            .hasMessageContaining("no driver")
        assertThat(state.statusOf(id)).isEqualTo("CONFIRMED")
        assertThat(state.isProcessed(command.eventId)).isFalse()
    }

    private fun setDriverStatus(
        driverId: UUID,
        status: String,
    ) {
        jdbcTemplate.update("UPDATE drivers SET status = ? WHERE id = ?", status, driverId)
    }

    private fun confirmedDelivery() = deliveries.create().also { deliveries.changeStatus(it, DeliveryStatusJpa.CONFIRMED) }
}
