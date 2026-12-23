package dev.atinder.readmerunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import dev.atinder.readmerunner.entity.Run;
import dev.atinder.readmerunner.repository.RunRepository;
import dev.atinder.readmerunner.sandbox.Language;
import dev.atinder.readmerunner.sandbox.Part;
import dev.atinder.readmerunner.service.GitHubClient;
import dev.atinder.readmerunner.service.GitHubClient.Repo;
import dev.atinder.readmerunner.service.Reaper;

@SpringBootTest(properties = "worker.token=test-token")
@AutoConfigureMockMvc
@Testcontainers
class QueueTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18");

    @MockitoBean
    GitHubClient github;
    @Autowired
    RunRepository runs;
    @Autowired
    Reaper reaper;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    TransactionTemplate transaction;
    @Autowired
    MockMvcTester mvc;

    @BeforeEach
    void emptyTheTable() {
        jdbc.update("DELETE FROM runs");
    }

    // --- claim ---

    @Test
    void claimTakesTheOldestRunAndRecordsTheOwner() {
        UUID newer = newRun();
        UUID older = newRun();
        jdbc.update("UPDATE runs SET created_at = now() - interval '1 hour' WHERE id = ?", older);

        assertThat(runs.claim("A").orElseThrow().getId()).isEqualTo(older);

        Map<String, Object> row = row(older);
        assertThat(row).containsEntry("status", "RUNNING").containsEntry("worker_id", "A").containsEntry("attempt", 1);
        assertThat(row.get("started_at")).isNotNull();
        assertThat(secondsLeft(older)).isBetween(25.0, 30.0);
        assertThat(row(newer)).containsEntry("status", "QUEUED");
    }

    @Test
    void workersRacingNeverGetTheSameRun() throws Exception {
        int workers = 8;
        int jobs = 40;
        for (int i = 0; i < jobs; i++) {
            newRun();
        }
        CyclicBarrier start = new CyclicBarrier(workers);
        Callable<List<UUID>> worker = () -> {
            List<UUID> mine = new ArrayList<>();
            start.await(10, TimeUnit.SECONDS);
            Optional<Run> run;
            while ((run = runs.claim(Thread.currentThread().getName())).isPresent()) {
                mine.add(run.get().getId());
            }
            return mine;
        };

        List<UUID> claimed = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(workers)) {
            List<Future<List<UUID>>> results = new ArrayList<>();
            for (int i = 0; i < workers; i++) {
                results.add(pool.submit(worker));
            }
            for (Future<List<UUID>> result : results) {
                claimed.addAll(result.get(30, TimeUnit.SECONDS));
            }
        }

        assertThat(claimed).hasSize(jobs).doesNotHaveDuplicates();
    }

    @Test
    void claimSkipsALockedRunInsteadOfWaiting() {
        UUID locked = newRun();
        UUID free = newRun();
        jdbc.update("UPDATE runs SET created_at = now() - interval '1 hour' WHERE id = ?", locked);

        transaction.executeWithoutResult(tx -> {
            jdbc.queryForList("SELECT id FROM runs WHERE id = ? FOR UPDATE", locked);
            Optional<Run> other = CompletableFuture.supplyAsync(() -> runs.claim("B"))
                    .orTimeout(5, TimeUnit.SECONDS).join();
            assertThat(other.orElseThrow().getId()).isEqualTo(free);
        });
    }

    // --- ownership ---

    @Test
    void aWorkerThatLostTheRunIsRefused() {
        UUID id = newRun();
        runs.claim("A");
        expireLease(id);
        reaper.reap();
        runs.claim("B");
        Map<String, Object> before = row(id);

        assertThat(post("/internal/runs/" + id + "/heartbeat", "{\"workerId\":\"A\",\"attempt\":1}")).hasStatus(409);
        assertThat(post("/internal/runs/" + id + "/complete",
                "{\"workerId\":\"A\",\"attempt\":1,\"succeeded\":true}")).hasStatus(409);

        assertThat(row(id)).isEqualTo(before).containsEntry("worker_id", "B").containsEntry("attempt", 2);
    }

    @Test
    void anOldAttemptIsRefusedEvenFromTheSameWorker() {
        UUID id = newRun();
        runs.claim("A");
        expireLease(id);
        reaper.reap();
        runs.claim("A");

        assertThat(runs.heartbeat(id, "A", 1)).isZero();
        assertThat(runs.finish(id, "A", 1, "SUCCEEDED", null)).isZero();
        assertThat(runs.heartbeat(id, "A", 2)).isOne();
    }

    @Test
    void anotherWorkerIsRefusedEvenWithTheRightAttempt() {
        UUID id = newRun();
        runs.claim("A");

        assertThat(runs.heartbeat(id, "B", 1)).isZero();
        assertThat(runs.finish(id, "B", 1, "SUCCEEDED", null)).isZero();
    }

    @Test
    void heartbeatRenewsTheLease() {
        UUID id = newRun();
        runs.claim("A");
        jdbc.update("UPDATE runs SET lease_until = now() + interval '5 seconds' WHERE id = ?", id);

        assertThat(post("/internal/runs/" + id + "/heartbeat", "{\"workerId\":\"A\",\"attempt\":1}")).hasStatus(204);

        assertThat(secondsLeft(id)).isBetween(25.0, 30.0);
    }

    // --- reaper ---

    @Test
    void reaperRequeuesTwiceThenFails() {
        UUID id = newRun();
        for (int attempt = 1; attempt <= 2; attempt++) {
            assertThat(runs.claim("A").orElseThrow().getAttempt()).isEqualTo(attempt);
            expireLease(id);
            reaper.reap();
            assertThat(row(id)).containsEntry("status", "QUEUED").containsEntry("worker_id", null)
                    .containsEntry("lease_until", null);
        }
        assertThat(runs.claim("A").orElseThrow().getAttempt()).isEqualTo(3);
        expireLease(id);
        reaper.reap();

        assertThat(row(id)).containsEntry("status", "FAILED")
                .containsEntry("failure_reason", "Worker lost after 3 attempts");
        assertThat(row(id).get("finished_at")).isNotNull();
    }

    @Test
    void reaperLeavesALiveRunAlone() {
        UUID id = newRun();
        runs.claim("A");

        reaper.reap();

        assertThat(row(id)).containsEntry("status", "RUNNING").containsEntry("worker_id", "A");
    }

    // --- over HTTP ---

    @Test
    void aRunGoesFromStartToFailedOverHttp() {
        when(github.find("a", "b")).thenReturn(
                new Repo("a/b", null, 0, 1, "abc123", List.of(new Part("", Language.NODE)), List.of("package.json")));
        assertThat(mvc.post().uri("/runs").contentType(MediaType.APPLICATION_JSON)
                .content("{\"repoUrl\":\"https://github.com/a/b.git\"}")).hasStatus(202);
        UUID id = jdbc.queryForObject("SELECT id FROM runs", UUID.class);

        assertThat(post("/internal/jobs/claim", "{\"workerId\":\"A\"}")).hasStatusOk().bodyJson()
                .isLenientlyEqualTo("{\"id\":\"" + id + "\",\"repoUrl\":\"https://github.com/a/b\",\"attempt\":1}");
        assertThat(post("/internal/jobs/claim", "{\"workerId\":\"B\"}")).hasStatus(204);

        String complete = "/internal/runs/" + id + "/complete";
        assertThat(post(complete, "{\"workerId\":\"A\",\"attempt\":1,\"succeeded\":false}")).hasStatus(400);
        assertThat(post(complete,
                "{\"workerId\":\"A\",\"attempt\":1,\"succeeded\":false,\"failureReason\":\"npm test exited 1\"}"))
                .hasStatus(204);

        assertThat(mvc.get().uri("/runs/" + id)).hasStatusOk().bodyJson()
                .isLenientlyEqualTo("{\"status\":\"FAILED\",\"failureReason\":\"npm test exited 1\"}");
        assertThat(row(id).get("finished_at")).isNotNull();
    }

    @Test
    void badRequestsAreRefused() {
        assertThat(mvc.post().uri("/runs").contentType(MediaType.APPLICATION_JSON)
                .content("{\"repoUrl\":\"https://gitlab.com/a/b\"}")).hasStatus(400);
        assertThat(mvc.post().uri("/runs").contentType(MediaType.APPLICATION_JSON).content("{}")).hasStatus(400);
        assertThat(mvc.get().uri("/runs/" + UUID.randomUUID())).hasStatus(404);
    }

    @Test
    void workerCallsNeedTheToken() {
        newRun();
        String body = "{\"workerId\":\"A\"}";

        assertThat(mvc.post().uri("/internal/jobs/claim").contentType(MediaType.APPLICATION_JSON).content(body))
                .hasStatus(401);
        assertThat(mvc.post().uri("/internal/jobs/claim").header("Authorization", "Bearer wrong")
                .contentType(MediaType.APPLICATION_JSON).content(body)).hasStatus(401);

        assertThat(jdbc.queryForObject("SELECT status FROM runs", String.class)).isEqualTo("QUEUED");
    }

    private UUID newRun() {
        return runs.save(new Run("https://github.com/a/b", "abc123")).getId();
    }

    private void expireLease(UUID id) {
        jdbc.update("UPDATE runs SET lease_until = now() - interval '1 second' WHERE id = ?", id);
    }

    private Map<String, Object> row(UUID id) {
        return jdbc.queryForMap("SELECT * FROM runs WHERE id = ?", id);
    }

    private double secondsLeft(UUID id) {
        return jdbc.queryForObject("SELECT extract(epoch FROM lease_until - now()) FROM runs WHERE id = ?",
                Double.class, id);
    }

    private MvcTestResult post(String uri, String json) {
        return mvc.post().uri(uri).header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON).content(json).exchange();
    }
}
