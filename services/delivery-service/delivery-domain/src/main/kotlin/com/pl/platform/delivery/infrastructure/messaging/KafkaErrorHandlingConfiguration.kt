package com.pl.platform.delivery.infrastructure.messaging

import com.pl.platform.delivery.domain.DomainException
import org.apache.kafka.common.TopicPartition
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.kafka.core.KafkaOperations
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer
import org.springframework.kafka.listener.DefaultErrorHandler
import org.springframework.util.backoff.FixedBackOff
import tools.jackson.core.JacksonException
import java.time.Duration

/**
 * A payment event that fails is retried (a database hiccup, or a concurrent change of the same delivery rejected by
 * its version), then published to the dead letter topic with the kafka_dlt-* headers, and the listener moves on.
 * Without this Spring's default handler logs the record after 10 attempts and commits its offset: the event is lost
 * (e.g. payment.paid when no driver is available - a paid delivery would stay without a driver, with no trace).
 * An unreadable record or a domain error (no active driver, wrong status) is not retried: it goes to the dead letter
 * topic at once, to be replayed when the cause is fixed. Spring Boot applies this CommonErrorHandler bean to the
 * auto-configured listener container factory.
 */
@Configuration
@ConditionalOnProperty(prefix = "delivery", name = ["event-bus"], havingValue = "kafka")
class KafkaErrorHandlingConfiguration {
    @Bean
    fun kafkaErrorHandler(
        template: KafkaOperations<Any, Any>,
        @Value("\${delivery.kafka.dead-letter-topic}") deadLetterTopic: String,
        @Value("\${delivery.kafka.retries}") retries: Long,
        @Value("\${delivery.kafka.retry-backoff}") retryBackoff: Duration,
    ): DefaultErrorHandler {
        // Partition -1: let Kafka pick one, the DLQ does not mirror the partitions of the source topics.
        val recoverer = DeadLetterPublishingRecoverer(template) { _, _ -> TopicPartition(deadLetterTopic, -1) }
        return DefaultErrorHandler(recoverer, FixedBackOff(retryBackoff.toMillis(), retries)).apply {
            addNotRetryableExceptions(JacksonException::class.java, DomainException::class.java)
        }
    }
}
