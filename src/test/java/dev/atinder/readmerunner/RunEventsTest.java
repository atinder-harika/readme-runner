package dev.atinder.readmerunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import dev.atinder.readmerunner.config.KafkaConfig;
import dev.atinder.readmerunner.entity.Run;
import dev.atinder.readmerunner.repository.EventRepository.RunEvent;
import dev.atinder.readmerunner.repository.RunRepository;
import dev.atinder.readmerunner.service.Reaper;
import tools.jackson.databind.json.JsonMapper;

/** Run events, from the database through a real Kafka and into the history. */
@Testcontainers // First, so the app stops before its Kafka does. The other way round takes 30 seconds longer.
@SpringBootTest(properties = {"worker.token=test-token", "events.enabled=true"})
@DirtiesContext
class RunEventsTest {

    private static final Duration SOON = Duration.ofSeconds(30);

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18");
    @Container
    @ServiceConnection
    static KafkaContainer kafka = new KafkaContainer("apache/kafka:4.2.0");

    @Autowired
    RunRepository runs;
    @Autowired
    Reaper reaper;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    TransactionTemplate transaction;
    @Autowired
    KafkaTemplate<String, String> template;
    @Autowired
    ConsumerFactory<String, String> consumers;
    @Autowired
    JsonMapper json;

    @BeforeEach
    void noRunsAreWaiting() {
        jdbc.update("DELETE FROM runs");
    }

    @Test
    void aRetriedRunKeepsItsWholeStory() {
        UUID id = newRun();
        runs.claim("A");
        jdbc.update("UPDATE runs SET lease_until = now() - interval '1 second' WHERE id = ?", id);
        reaper.reap();
        runs.claim("B");
        runs.heartbeat(id, "B", 2);
        runs.finish(id, "B", 2, "FAILED", "It broke");

        await().atMost(SOON).untilAsserted(() -> assertThat(history(id)).containsExactly("QUEUED 0 null",
                "RUNNING 1 null", "QUEUED 1 null", "RUNNING 2 null", "FAILED 2 It broke"));
        await().atMost(SOON).untilAsserted(() -> assertThat(waiting(id)).isZero());
    }

    @Test
    void aChangeThatIsUndoneSendsNothing() {
        UUID id = newRun();
        transaction.executeWithoutResult(t -> {
            runs.claim("A");
            t.setRollbackOnly();
        });

        await().atMost(SOON).untilAsserted(() -> assertThat(history(id)).containsExactly("QUEUED 0 null"));
        assertThat(waiting(id)).isZero();
    }

    @Test
    void anEventThatArrivesTwiceIsStoredOnce() {
        UUID id = UUID.randomUUID();
        String event = event(9_000_001L, id, "RUNNING");
        template.send(KafkaConfig.RUN_EVENTS, id.toString(), event);
        template.send(KafkaConfig.RUN_EVENTS, id.toString(), event);
        template.send(KafkaConfig.RUN_EVENTS, id.toString(), event(9_000_002L, id, "FAILED"));

        // Same key, so once the last one is stored, both copies were read.
        await().atMost(SOON).untilAsserted(() -> assertThat(history(id)).containsExactly("RUNNING 1 null", "FAILED 1 null"));
    }

    @Test
    void aBadMessageDoesNotBlockTheNextOne() {
        UUID id = UUID.randomUUID();
        template.send(KafkaConfig.RUN_EVENTS, id.toString(), "not json");
        template.send(KafkaConfig.RUN_EVENTS, id.toString(), "{}");
        template.send(KafkaConfig.RUN_EVENTS, id.toString(), event(9_000_003L, id, "RUNNING"));

        await().atMost(SOON).untilAsserted(() -> assertThat(history(id)).containsExactly("RUNNING 1 null"));
        template.setConsumerFactory(consumers);
        assertThat(template.receive(KafkaConfig.UNREADABLE, 0, 0, Duration.ofSeconds(10)).value()).isEqualTo("not json");
        assertThat(template.receive(KafkaConfig.UNREADABLE, 0, 1, Duration.ofSeconds(10)).value()).isEqualTo("{}");
    }

    @Test
    void runsStillWorkWhileKafkaIsDownAndEventsArriveLater() throws Exception {
        kafka.getDockerClient().pauseContainerCmd(kafka.getContainerId()).exec();
        UUID id;
        try {
            id = newRun();
            assertThat(runs.claim("A").orElseThrow().getId()).isEqualTo(id);
            Thread.sleep(12_000); // longer than the 10 seconds after which a send fails
            assertThat(waiting(id)).isEqualTo(2);
            assertThat(history(id)).isEmpty();
        } finally {
            kafka.getDockerClient().unpauseContainerCmd(kafka.getContainerId()).exec();
        }

        await().atMost(SOON).untilAsserted(() -> assertThat(history(id)).containsExactly("QUEUED 0 null", "RUNNING 1 null"));
        await().atMost(SOON).untilAsserted(() -> assertThat(waiting(id)).isZero());
    }

    @Test
    void historyIsNotLostWhenItCannotBeStoredForAWhile() throws Exception {
        UUID id = UUID.randomUUID();
        jdbc.execute("ALTER TABLE run_history RENAME TO run_history_gone");
        try {
            template.send(KafkaConfig.RUN_EVENTS, id.toString(), event(9_000_004L, id, "RUNNING")).get();
            Thread.sleep(5_000); // several failed tries
        } finally {
            jdbc.execute("ALTER TABLE run_history_gone RENAME TO run_history");
        }

        await().atMost(SOON).untilAsserted(() -> assertThat(history(id)).containsExactly("RUNNING 1 null"));
    }

    private UUID newRun() {
        return runs.save(new Run("https://github.com/owner/repo", "a".repeat(40))).getId();
    }

    private String event(long eventId, UUID runId, String status) {
        return json.writeValueAsString(new RunEvent(eventId, runId, "https://github.com/owner/repo", null, status, 1, null,
                OffsetDateTime.now()));
    }

    private int waiting(UUID runId) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox WHERE run_id = ?", Integer.class, runId);
    }

    private List<String> history(UUID runId) {
        return jdbc.query("SELECT * FROM run_history WHERE run_id = ? ORDER BY event_id", (row, i) -> row.getString("status")
                + " " + row.getInt("attempt") + " " + row.getString("failure_reason"), runId);
    }
}
