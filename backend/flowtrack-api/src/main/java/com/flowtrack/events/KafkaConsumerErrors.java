package com.flowtrack.events;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.RetryListener;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
public class KafkaConsumerErrors {
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> producer, MeterRegistry meters) {
        var published = Counter.builder("flowtrack.kafka.dead.letter.published")
                .description("Successful dead-letter publications by Kafka consumer groups")
                .register(meters);
        var recoverer = new DeadLetterPublishingRecoverer(producer,
                (record, error) -> new TopicPartition(record.topic() + ".dlt", -1));
        recoverer.setFailIfSendResultIsError(true);

        var handler = new DefaultErrorHandler(recoverer, new FixedBackOff(1000, 3));
        handler.setRetryListeners(new RetryListener() {
            @Override
            public void failedDelivery(ConsumerRecord<?, ?> record, Exception error, int attempt) {
                // Count only successful dead-letter publications.
            }

            @Override
            public void recovered(ConsumerRecord<?, ?> record, Exception error) {
                published.increment();
            }
        });
        return handler;
    }
}
