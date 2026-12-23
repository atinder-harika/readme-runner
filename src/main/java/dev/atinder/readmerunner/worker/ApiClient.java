package dev.atinder.readmerunner.worker;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import dev.atinder.readmerunner.sandbox.RunExecutor.RunResult;

/** The worker's only link to the rest of the system. It has no database access. */
@Component
@Profile("worker")
class ApiClient {

    record Job(UUID id, String repoUrl, String commitSha, int attempt, List<String> install, String run) {
    }

    private final RestClient api;
    private final String workerId = "worker-" + UUID.randomUUID();

    ApiClient(@Value("${worker.api-url}") String url, @Value("${worker.token}") String token) {
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(5_000);
        requests.setReadTimeout(5_000);
        this.api = RestClient.builder().requestFactory(requests).baseUrl(url)
                .defaultHeader("Authorization", "Bearer " + token).build();
    }

    Optional<Job> claim() {
        return Optional.ofNullable(api.post().uri("/internal/jobs/claim").body(Map.of("workerId", workerId))
                .retrieve().body(Job.class));
    }

    /** Throws HttpClientErrorException.Conflict when this worker no longer owns the run. */
    void heartbeat(Job job) {
        api.post().uri("/internal/runs/{id}/heartbeat", job.id())
                .body(Map.of("workerId", workerId, "attempt", job.attempt())).retrieve().toBodilessEntity();
    }

    void sendLogs(Job job, List<LogShipper.Line> lines) {
        api.post().uri("/internal/runs/{id}/logs", job.id())
                .body(Map.of("workerId", workerId, "attempt", job.attempt(), "lines", lines))
                .retrieve().toBodilessEntity();
    }

    void complete(Job job, RunResult result) {
        api.post().uri("/internal/runs/{id}/complete", job.id())
                .body(Map.of("workerId", workerId, "attempt", job.attempt(), "succeeded", result.succeeded(),
                        "failureReason", result.succeeded() ? "" : result.failureReason(),
                        "findings", result.findings()))
                .retrieve().toBodilessEntity();
    }
}
