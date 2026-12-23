package dev.atinder.readmerunner.service;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import dev.atinder.readmerunner.config.KafkaConfig;
import dev.atinder.readmerunner.repository.EventRepository;
import dev.atinder.readmerunner.repository.EventRepository.RunEvent;
import tools.jackson.databind.json.JsonMapper;

/** Moves events from the outbox to Kafka. They stay in the outbox until Kafka confirms them, so none get lost. */
@Component
@Profile("!worker")
@ConditionalOnBooleanProperty("events.enabled")
public class EventRelay {

    private static final Logger log = LoggerFactory.getLogger(EventRelay.class);
    private static final int BATCH = 100;

    private final EventRepository events;
    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;

    public EventRelay(EventRepository events, KafkaTemplate<String, String> kafka, JsonMapper json) {
        this.events = events;
        this.kafka = kafka;
        this.json = json;
    }

    @Scheduled(fixedDelay = 1_000)
    @Transactional
    public void send() {
        if (!events.lockForSending()) {
            return;
        }
        List<RunEvent> batch = events.unsent(BATCH);
        if (batch.isEmpty()) {
            return;
        }
        try {
            // The run id is the key: Kafka keeps messages with the same key in order.
            CompletableFuture<?>[] sent = batch.stream()
                    .map(e -> kafka.send(KafkaConfig.RUN_EVENTS, e.runId().toString(), json.writeValueAsString(e)))
                    .toArray(CompletableFuture[]::new);
            CompletableFuture.allOf(sent).get(15, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } catch (Exception e) {
            log.warn("Kafka didn't take {} events, trying again soon: {}", batch.size(), e.getMessage());
            return;
        }
        events.deleteSent(batch);
    }
}
