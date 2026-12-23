package dev.atinder.readmerunner.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!worker")
public class PlanRepository {

    /** run is null when there are no usable commands. */
    public record Plan(String summary, List<String> install, String run) {
    }

    private final JdbcTemplate jdbc;

    public PlanRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Plan> find(String repoUrl, String commitSha) {
        return jdbc.query("SELECT summary, install, run FROM plans WHERE repo_url = ? AND commit_sha = ?",
                (row, i) -> new Plan(row.getString(1),
                        row.getString(2) == null ? List.of() : row.getString(2).lines().toList(), row.getString(3)),
                repoUrl, commitSha).stream().findFirst();
    }

    public void save(String repoUrl, String commitSha, Plan plan) {
        jdbc.update("""
                INSERT INTO plans (repo_url, commit_sha, summary, install, run) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """, repoUrl, commitSha, plan.summary(), String.join("\n", plan.install()), plan.run());
    }
}
