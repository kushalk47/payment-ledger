package com.kushalk.ledger.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

@Configuration
public class KafkaConfig {

    @Bean
    NewTopic ledgerEventsTopic(@Value("${ledger.outbox.topic}") String topic,
                               @Value("${ledger.outbox.partitions:3}") int partitions) {
        return TopicBuilder.name(topic).partitions(partitions).replicas(1).build();
    }

    @Bean
    NewTopic ledgerEventsDlt(@Value("${ledger.outbox.dlt-topic}") String topic) {
        return TopicBuilder.name(topic).partitions(1).replicas(1).build();
    }

    /** Picked up by the auto-configured listener container factory. */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> template,
                                          @Value("${ledger.outbox.dlt-topic}") String dltTopic,
                                          @Value("${ledger.consumer.retry.max-retries}") int maxRetries,
                                          @Value("${ledger.consumer.retry.initial-interval-ms}") long initialMs,
                                          @Value("${ledger.consumer.retry.multiplier}") double multiplier,
                                          @Value("${ledger.consumer.retry.max-interval-ms}") long maxMs) {
        return errorHandler(template, dltTopic, maxRetries, initialMs, multiplier, maxMs);
    }

    public static DefaultErrorHandler errorHandler(KafkaOperations<String, String> ops, String dltTopic,
                                                   int maxRetries, long initialMs, double multiplier, long maxMs) {
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer(ops, dltTopic),
                backOff(maxRetries, initialMs, multiplier, maxMs));
        // a payload that cannot be parsed will never parse: dead-letter it straight away
        handler.addNotRetryableExceptions(JsonProcessingException.class);
        return handler;
    }

    /** Dead letters keep the original headers and add the exception details; the partition is left to the producer. */
    public static DeadLetterPublishingRecoverer recoverer(KafkaOperations<String, String> ops, String dltTopic) {
        return new DeadLetterPublishingRecoverer(ops, (record, e) -> new TopicPartition(dltTopic, -1));
    }

    public static ExponentialBackOff backOff(int maxRetries, long initialMs, double multiplier, long maxMs) {
        ExponentialBackOff backOff = new ExponentialBackOff(initialMs, multiplier);
        backOff.setMaxInterval(maxMs);
        backOff.setMaxAttempts(maxRetries);
        return backOff;
    }
}
