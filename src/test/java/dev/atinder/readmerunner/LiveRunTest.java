package dev.atinder.readmerunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import dev.atinder.readmerunner.entity.Run;
import dev.atinder.readmerunner.repository.RunRepository;
import dev.atinder.readmerunner.sandbox.Language;
import dev.atinder.readmerunner.sandbox.Part;
import dev.atinder.readmerunner.service.GitHubClient;
import dev.atinder.readmerunner.service.GitHubClient.Repo;

/** The page, starting a run, and its live log, over real HTTP. */
@SpringBootTest(properties = "worker.token=test-token", webEnvironment = WebEnvironment.RANDOM_PORT)
@Testcontainers
class LiveRunTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18");

    @MockitoBean
    GitHubClient github;
    @Autowired
    RunRepository runs;
    @Autowired
    JdbcTemplate jdbc;
    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM runs");
        when(github.find(anyString(), anyString())).thenReturn(repo(100));
    }

    // --- logs ---

    @Test
    void streamSendsLinesThenTheResultAndEnds() throws Exception {
        UUID id = claimedRun();
        assertThat(sendLines(id, "A", 1, line(0, "first"), line(1, "second"))).isEqualTo(204);
        var stream = CompletableFuture.supplyAsync(() -> get("/runs/" + id + "/logs"));
        Thread.sleep(1_200);
        sendLines(id, "A", 1, line(2, "third, while someone watches"));
        runs.finish(id, "A", 1, "FAILED", "It broke");

        assertThat(stream.get()).containsSubsequence("first", "second", "third, while someone watches",
                "event:done", "It broke");
    }

    @Test
    void reconnectingContinuesAfterTheLastLine() throws Exception {
        UUID id = claimedRun();
        sendLines(id, "A", 1, line(0, "already seen"), line(1, "new"));
        runs.finish(id, "A", 1, "SUCCEEDED", null);
        Long firstId = jdbc.queryForObject("SELECT min(id) FROM run_logs", Long.class);

        assertThat(get("/runs/" + id + "/logs", "Last-Event-ID", firstId.toString()))
                .contains("new").doesNotContain("already seen");
    }

    @Test
    void aBatchSentTwiceIsStoredOnce() throws Exception {
        UUID id = claimedRun();
        sendLines(id, "A", 1, line(0, "once"));
        assertThat(sendLines(id, "A", 1, line(0, "once"))).isEqualTo(204);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM run_logs", Integer.class)).isEqualTo(1);
    }

    @Test
    void aWorkerThatLostTheRunCannotAddLines() throws Exception {
        UUID id = claimedRun();

        assertThat(sendLines(id, "B", 1, line(0, "fake"))).isEqualTo(409);
        assertThat(sendLines(id, "A", 2, line(0, "fake"))).isEqualTo(409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM run_logs", Integer.class)).isZero();
    }

    @Test
    void unknownRunHasNoLog() throws Exception {
        assertThat(status("/runs/" + UUID.randomUUID() + "/logs")).isEqualTo(404);
    }

    // --- starting ---

    @Test
    void startingRemembersTheExactVersion() throws Exception {
        assertThat(start("https://github.com/a/b")).isEqualTo(202);
        assertThat(runs.claim("A").orElseThrow().getCommitSha()).isEqualTo("abc123");
    }

    @Test
    void refusesMissingAndHugeRepos() throws Exception {
        when(github.find("a", "huge")).thenReturn(repo(500_001));
        when(github.find("a", "gone")).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "No such repo"));

        assertThat(start("https://github.com/a/huge")).isEqualTo(400);
        assertThat(start("https://github.com/a/gone")).isEqualTo(404);
        assertThat(runs.count()).isZero();
    }

    // --- page ---

    @Test
    void pageShowsTheRepoAndPreviewTagsWithoutStartingARun() throws Exception {
        assertThat(get("/octocat/Hello-World.git")).contains("data-repo=\"octocat/Hello-World\"",
                "og:title\" content=\"Does octocat/Hello-World run?\"");
        assertThat(get("/")).contains("Run any").doesNotContain("data-repo");
        assertThat(runs.count()).isZero();
    }

    @Test
    void pageRefusesOddNamesAndForbidsForeignScripts() throws Exception {
        assertThat(status("/a/%3Cscript%3E")).isEqualTo(404);
        assertThat(status("/-a/b")).isEqualTo(404);
        assertThat(status("/assets/page/app.js")).isEqualTo(200);
        var headers = http.send(request("/").build(), BodyHandlers.discarding()).headers();
        assertThat(headers.firstValue("Content-Security-Policy").orElseThrow()).contains("script-src 'self';");
    }

    // --- helpers ---

    private static Repo repo(long sizeKb) {
        return new Repo("a/b", "A test repo", 1, sizeKb, "abc123", List.of(new Part("", Language.NODE)), List.of("package.json"));
    }

    private UUID claimedRun() {
        runs.save(new Run("https://github.com/a/b", "abc123"));
        return runs.claim("A").orElseThrow().getId();
    }

    private static String line(int seq, String text) {
        return "{\"seq\":" + seq + ",\"stage\":\"run\",\"text\":\"" + text + "\"}";
    }

    private int sendLines(UUID id, String worker, int attempt, String... lines) throws Exception {
        return post("/internal/runs/" + id + "/logs", "{\"workerId\":\"" + worker + "\",\"attempt\":" + attempt
                + ",\"lines\":[" + String.join(",", lines) + "]}");
    }

    private int start(String url) throws Exception {
        return post("/runs", "{\"repoUrl\":\"" + url + "\"}");
    }

    private int post(String path, String json) throws Exception {
        return http.send(request(path).header("Content-Type", "application/json")
                .header("Authorization", "Bearer test-token")
                .POST(HttpRequest.BodyPublishers.ofString(json)).build(), BodyHandlers.discarding()).statusCode();
    }

    private int status(String path) throws Exception {
        return http.send(request(path).build(), BodyHandlers.discarding()).statusCode();
    }

    private String get(String path, String... headers) {
        try {
            var request = request(path);
            if (headers.length > 0) {
                request.headers(headers);
            }
            return http.send(request.build(), BodyHandlers.ofString()).body();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(20));
    }
}
