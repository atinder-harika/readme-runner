package dev.atinder.readmerunner.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import dev.atinder.readmerunner.config.KafkaConfig;
import dev.atinder.readmerunner.repository.EventRepository;
import dev.atinder.readmerunner.repository.EventRepository.RunEvent;
import tools.jackson.databind.json.JsonMapper;

/** Reads run events from Kafka and stores them in run_history. */
@Component
@Profile("!worker")
@ConditionalOnBooleanProperty("events.enabled")
public class HistoryWriter {

    private final EventRepository events;
    private final JsonMapper json;

    public HistoryWriter(EventRepository events, JsonMapper json) {
        this.events = events;
        this.json = json;
    }

    @KafkaListener(topics = KafkaConfig.RUN_EVENTS, groupId = "run-history")
    void store(String message) {
        events.addToHistory(json.readValue(message, RunEvent.class));
    }
}
