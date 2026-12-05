package com.pl.platform.reconciliation.application

import com.pl.platform.reconciliation.testing.BaseIntegrationTest
import com.pl.platform.reconciliation.testing.ReconciliationEvents
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The settlement and the payment of a new delivery arrive at the same time: neither may fail, one row has both. */
class FirstEventsOfOneDeliveryTest : BaseIntegrationTest() {
    @Autowired
    lateinit var events: ReconciliationEvents

    @Autowired
    lateinit var transactionTemplate: TransactionTemplate

    @Test
    fun `the second first event waits for the first and updates its row instead of failing on the unique key`() {
        val deliveryId = UUID.randomUUID()
        val settlementInside = CountDownLatch(1)
        val releaseSettlement = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            // The settlement creates the reconciliation, but its transaction is held open before the commit.
            val settlement =
                pool.submit {
                    transactionTemplate.executeWithoutResult {
                        events.settlement(deliveryId, expected = "7.00")
                        settlementInside.countDown()
                        releaseSettlement.await(10, TimeUnit.SECONDS)
                    }
                }
            assertThat(settlementInside.await(10, TimeUnit.SECONDS)).isTrue()

            // The payment of the same delivery: there is no committed row to lock yet, it waits on the delivery.
            val payment = pool.submit { events.payment(deliveryId, amount = "9.00") }
            Thread.sleep(500)
            assertThat(payment.isDone).isFalse()

            releaseSettlement.countDown()
            settlement.get(10, TimeUnit.SECONDS)
            // Before: the payment also found nothing, inserted, and failed on uq_reconciliations_delivery_id -
            // it lived only thanks to the Kafka retry.
            payment.get(10, TimeUnit.SECONDS)
        } finally {
            releaseSettlement.countDown()
            pool.shutdownNow()
        }

        assertThat(events.count(deliveryId)).isEqualTo(1)
        val state = events.stateOf(deliveryId)
        assertThat(state["status"]).isEqualTo("DISCREPANCY")
        assertThat(state["difference"] as BigDecimal).isEqualByComparingTo("2.00")
    }
}
