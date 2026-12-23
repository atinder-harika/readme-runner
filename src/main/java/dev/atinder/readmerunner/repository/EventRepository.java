package dev.atinder.readmerunner.repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Events are added to the outbox by a database trigger, see V4__create_run_events.sql. */
@Repository
@Profile("!worker")
public class EventRepository {

    /** A run got a new status. This is also the message in Kafka. */
    public record RunEvent(Long id, UUID runId, String repoUrl, String commitSha, String status, Integer attempt,
            String failureReason, OffsetDateTime happenedAt) {
    }

    private static final long RELAY_LOCK = 4_001;

    private final JdbcTemplate jdbc;

    public EventRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Only one server may send at a time, or a run's events could be sent in the wrong order. Freed on commit. */
    public boolean lockForSending() {
        return jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(?)", Boolean.class, RELAY_LOCK);
    }

    public List<RunEvent> unsent(int limit) {
        return jdbc.query("SELECT * FROM outbox ORDER BY id LIMIT ?", (row, i) -> new RunEvent(row.getLong("id"),
                row.getObject("run_id", UUID.class), row.getString("repo_url"), row.getString("commit_sha"),
                row.getString("status"), row.getInt("attempt"), row.getString("failure_reason"),
                row.getObject("happened_at", OffsetDateTime.class)), limit);
    }

    public void deleteSent(List<RunEvent> events) {
        jdbc.batchUpdate("DELETE FROM outbox WHERE id = ?", events.stream().map(e -> new Object[] {e.id()}).toList());
    }

    public void addToHistory(RunEvent event) {
        jdbc.update("""
                INSERT INTO run_history (event_id, run_id, repo_url, commit_sha, status, attempt, failure_reason, happened_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (event_id) DO NOTHING
                """, event.id(), event.runId(), event.repoUrl(), event.commitSha(), event.status(), event.attempt(),
                event.failureReason(), event.happenedAt());
    }
}
