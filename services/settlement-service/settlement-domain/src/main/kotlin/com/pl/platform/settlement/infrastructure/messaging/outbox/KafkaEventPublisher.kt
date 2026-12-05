package com.pl.platform.settlement.infrastructure.messaging.outbox

import com.pl.platform.common.messaging.OutboxMessage
import com.pl.platform.common.messaging.port.EventPublisher
import org.apache.kafka.clients.producer.ProducerRecord
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.stereotype.Component
import java.time.Duration
import java.util.concurrent.TimeUnit

@Component
@ConditionalOnProperty(
    prefix = "settlement",
    name = ["event-bus"],
    havingValue = "kafka"
)
class KafkaEventPublisher(
    private val kafkaTemplate: KafkaTemplate<String, String>,
    private val eventToTopic: EventToTopic
) : EventPublisher {

    companion object {
        const val HEADER_EVENT_VERSION = "event-version"
        val SEND_TIMEOUT: Duration = Duration.ofSeconds(30)
    }

    override fun publish(event: OutboxMessage) {

        val record = ProducerRecord(
            eventToTopic.map(event.eventType, event.module),
            event.aggregateId.toString(),
            event.payload
        )
        record.headers().add(
            HEADER_EVENT_VERSION,
            "1".toByteArray()
        )
        
        // Bounded wait, shorter than the outbox claim (JpaOutboxRepository.CLAIM_LOCK): a slow broker must not
        // let another instance claim the same row and publish it a second time.
        kafkaTemplate.send(record).get(SEND_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
    }

}