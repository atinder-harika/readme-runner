package dev.atinder.readmerunner.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

import tools.jackson.core.JacksonException;

@Configuration
@Profile("!worker")
@ConditionalOnBooleanProperty("events.enabled")
public class KafkaConfig {

    public static final String RUN_EVENTS = "run-events";
    /** Messages we can't read go here, so one bad message doesn't block the rest. */
    public static final String UNREADABLE = "run-events-unreadable";

    // shortcut: one copy of each message, use 3 when there are 3 Kafka servers.
    @Bean
    NewTopic runEvents() {
        return TopicBuilder.name(RUN_EVENTS).partitions(3).replicas(1).build();
    }

    @Bean
    NewTopic unreadableEvents() {
        return TopicBuilder.name(UNREADABLE).partitions(1).replicas(1).build();
    }

    /** By default Spring gives up on a message after 10 quick tries, which would lose events while the database is down. */
    @Bean
    DefaultErrorHandler retryUntilItWorks(KafkaTemplate<String, String> kafka) {
        DefaultErrorHandler handler = new DefaultErrorHandler(
                new DeadLetterPublishingRecoverer(kafka, (message, e) -> new TopicPartition(UNREADABLE, 0)),
                new FixedBackOff(2_000, FixedBackOff.UNLIMITED_ATTEMPTS));
        // Trying these again can't help.
        handler.addNotRetryableExceptions(JacksonException.class, DataIntegrityViolationException.class);
        return handler;
    }
}
