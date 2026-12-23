package dev.atinder.readmerunner.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!worker")
public class FindingRepository {

    public record Finding(String tool, String severity, String description) {
    }

    private final JdbcTemplate jdbc;

    public FindingRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void add(UUID runId, List<Finding> findings) {
        jdbc.batchUpdate("INSERT INTO findings (run_id, tool, severity, description) VALUES (?, ?, ?, ?)", findings, 100,
                (row, finding) -> {
                    row.setObject(1, runId);
                    row.setString(2, finding.tool());
                    row.setString(3, finding.severity());
                    row.setString(4, finding.description());
                });
    }

    public List<Finding> of(UUID runId) {
        return jdbc.query("SELECT tool, severity, description FROM findings WHERE run_id = ? ORDER BY id",
                (row, i) -> new Finding(row.getString(1), row.getString(2), row.getString(3)), runId);
    }
}
