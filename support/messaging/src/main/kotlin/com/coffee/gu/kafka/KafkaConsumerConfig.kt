package com.coffee.gu.kafka

import com.coffee.gu.CoreException
import org.apache.kafka.clients.consumer.ConsumerConfig
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.serialization.StringDeserializer
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.kafka.annotation.EnableKafka
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory
import org.springframework.kafka.core.ConsumerFactory
import org.springframework.kafka.core.DefaultKafkaConsumerFactory
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.kafka.listener.CommonErrorHandler
import org.springframework.kafka.listener.ContainerProperties
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer
import org.springframework.kafka.listener.DefaultErrorHandler
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries
import org.springframework.kafka.support.serializer.JacksonJsonDeserializer

@Configuration(proxyBeanMethods = false)
@EnableKafka
class KafkaConsumerConfig(
    @param:Value("\${spring.kafka.bootstrap-servers:localhost:9092}")
    private val bootstrapServers: String,
    @param:Value("\${spring.kafka.listener.concurrency:3}")
    private val concurrency: Int,
    @param:Value("\${spring.kafka.listener.auto-startup:true}")
    private val autoStartup: Boolean,
) {
    companion object {
        const val INITIAL_RETRY_INTERVAL_MS = 500L
        const val RETRY_MULTIPLIER = 2.0
        const val MAX_RETRY_INTERVAL_MS = 4000L
        const val MAX_RETRY_ATTEMPTS = 3
    }

    @Bean
    @ConditionalOnMissingBean
    fun consumerFactory(): ConsumerFactory<String, Any> {
        val configProps = mutableMapOf<String, Any>(
            ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG to bootstrapServers,
            ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG to StringDeserializer::class.java,
            ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG to JacksonJsonDeserializer::class.java,
            ConsumerConfig.AUTO_OFFSET_RESET_CONFIG to "earliest",
            ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG to false,
            JacksonJsonDeserializer.TRUSTED_PACKAGES to "com.coffee.gu,com.coffee.gu.*",
        )
        return DefaultKafkaConsumerFactory(configProps)
    }

    @Bean
    @ConditionalOnMissingBean
    fun deadLetterPublishingRecoverer(
        kafkaTemplate: KafkaTemplate<String, Any>,
    ): DeadLetterPublishingRecoverer {
        return DeadLetterPublishingRecoverer(kafkaTemplate) { record, _ ->
            TopicPartition(record.topic() + KafkaTopic.DLT_SUFFIX, record.partition())
        }
    }

    @Bean
    @ConditionalOnMissingBean
    fun kafkaCommonErrorHandler(
        deadLetterPublishingRecoverer: DeadLetterPublishingRecoverer,
    ): CommonErrorHandler {
        val backOff = ExponentialBackOffWithMaxRetries(MAX_RETRY_ATTEMPTS).apply {
            initialInterval = INITIAL_RETRY_INTERVAL_MS
            multiplier = RETRY_MULTIPLIER
            maxInterval = MAX_RETRY_INTERVAL_MS
        }
        return DefaultErrorHandler(deadLetterPublishingRecoverer, backOff).apply {
            addNotRetryableExceptions(
                CoreException::class.java,
                IllegalArgumentException::class.java,
                IllegalStateException::class.java,
            )
        }
    }

    @Bean
    @ConditionalOnMissingBean
    fun kafkaListenerContainerFactory(
        consumerFactory: ConsumerFactory<String, Any>,
        kafkaCommonErrorHandler: CommonErrorHandler,
    ): ConcurrentKafkaListenerContainerFactory<String, Any> {
        return ConcurrentKafkaListenerContainerFactory<String, Any>().apply {
            setConsumerFactory(consumerFactory)
            setConcurrency(concurrency)
            setAutoStartup(autoStartup)
            setCommonErrorHandler(kafkaCommonErrorHandler)
            containerProperties.ackMode = ContainerProperties.AckMode.RECORD
        }
    }
}
