package dev.atinder.readmerunner.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Plain SQL instead of an entity, because lines are written in batches and never changed. */
@Repository
@Profile("!worker")
public class LogRepository {

    public record NewLine(int seq, String stage, String text) {
    }

    /** at is when the line was stored, in milliseconds since 1970. */
    public record Line(long id, int attempt, String stage, String text, long at) {
    }

    private final JdbcTemplate jdbc;

    public LogRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Returns false, and stores nothing, when this worker no longer owns the run. */
    @Transactional
    public boolean add(UUID runId, String workerId, int attempt, List<NewLine> lines) {
        // FOR SHARE stops the reaper from giving the run away until these lines are stored.
        boolean owned = !jdbc.queryForList("""
                SELECT 1 FROM runs
                WHERE id = ? AND status = 'RUNNING' AND worker_id = ? AND attempt = ?
                FOR SHARE
                """, runId, workerId, attempt).isEmpty();
        if (owned) {
            jdbc.batchUpdate("""
                    INSERT INTO run_logs (run_id, attempt, seq, stage, content) VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT (run_id, attempt, seq) DO NOTHING
                    """, lines, 500, (row, line) -> {
                row.setObject(1, runId);
                row.setInt(2, attempt);
                row.setInt(3, line.seq());
                row.setString(4, line.stage());
                row.setString(5, line.text());
            });
        }
        return owned;
    }

    public List<Line> after(UUID runId, long lastId, int limit) {
        return jdbc.query("""
                SELECT id, attempt, stage, content, created_at FROM run_logs
                WHERE run_id = ? AND id > ? ORDER BY id LIMIT ?
                """, (row, i) -> new Line(row.getLong(1), row.getInt(2), row.getString(3), row.getString(4),
                        row.getTimestamp(5).getTime()),
                runId, lastId, limit);
    }
}
