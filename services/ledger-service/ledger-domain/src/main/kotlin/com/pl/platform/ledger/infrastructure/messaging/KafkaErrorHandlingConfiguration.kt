package com.pl.platform.ledger.infrastructure.messaging

import com.pl.platform.ledger.domain.DomainException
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
 * A settlement event that fails is retried (a database hiccup), then published to the dead letter topic with the
 * kafka_dlt-* headers, and the listener moves on. Without this Spring's default handler logs the record after 10
 * attempts and commits its offset: the driver's posting is lost with no trace. An unreadable record or a domain
 * error is not retried. Spring Boot applies this CommonErrorHandler bean to the auto-configured listener container
 * factory.
 */
@Configuration
@ConditionalOnProperty(prefix = "ledger", name = ["event-bus"], havingValue = "kafka")
class KafkaErrorHandlingConfiguration {
    @Bean
    fun kafkaErrorHandler(
        template: KafkaOperations<Any, Any>,
        @Value("\${ledger.kafka.dead-letter-topic}") deadLetterTopic: String,
        @Value("\${ledger.kafka.retries}") retries: Long,
        @Value("\${ledger.kafka.retry-backoff}") retryBackoff: Duration,
    ): DefaultErrorHandler {
        // Partition -1: let Kafka pick one, the DLQ does not mirror the partitions of the source topics.
        val recoverer = DeadLetterPublishingRecoverer(template) { _, _ -> TopicPartition(deadLetterTopic, -1) }
        return DefaultErrorHandler(recoverer, FixedBackOff(retryBackoff.toMillis(), retries)).apply {
            addNotRetryableExceptions(JacksonException::class.java, DomainException::class.java)
        }
    }
}
