package dev.atinder.readmerunner.controller;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import dev.atinder.readmerunner.entity.RunStatus;
import dev.atinder.readmerunner.repository.LogRepository;
import dev.atinder.readmerunner.repository.LogRepository.NewLine;
import dev.atinder.readmerunner.repository.RunRepository;

/** What workers call. WorkerTokenInterceptor checks the token first. */
@RestController
@Profile("!worker")
@RequestMapping("/internal")
public class WorkerController {

    record ClaimRequest(@NotBlank String workerId) {
    }

    record ClaimResponse(UUID id, String repoUrl, String commitSha, int attempt) {
    }

    record HeartbeatRequest(@NotBlank String workerId, @NotNull Integer attempt) {
    }

    record LogLine(@NotNull Integer seq, @NotBlank String stage, @NotNull @Size(max = 2_000) String text) {
    }

    record LogsRequest(@NotBlank String workerId, @NotNull Integer attempt,
            @NotNull @Size(max = 500) List<@Valid LogLine> lines) {
    }

    record CompleteRequest(@NotBlank String workerId, @NotNull Integer attempt, @NotNull Boolean succeeded,
            String failureReason) {

        @AssertTrue(message = "a failed run needs a failureReason")
        boolean isReasonGivenWhenFailed() {
            return !Boolean.FALSE.equals(succeeded) || (failureReason != null && !failureReason.isBlank());
        }
    }

    private final RunRepository runs;
    private final LogRepository logs;

    public WorkerController(RunRepository runs, LogRepository logs) {
        this.runs = runs;
        this.logs = logs;
    }

    @PostMapping("/jobs/claim")
    ResponseEntity<ClaimResponse> claim(@Valid @RequestBody ClaimRequest request) {
        return runs.claim(request.workerId())
                .map(run -> ResponseEntity.ok(new ClaimResponse(run.getId(), run.getRepoUrl(), run.getCommitSha(), run.getAttempt())))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/runs/{id}/heartbeat")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void heartbeat(@PathVariable UUID id, @Valid @RequestBody HeartbeatRequest request) {
        requireOwned(runs.heartbeat(id, request.workerId(), request.attempt()));
    }

    @PostMapping("/runs/{id}/logs")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logs(@PathVariable UUID id, @Valid @RequestBody LogsRequest request) {
        List<NewLine> lines = request.lines().stream()
                .map(line -> new NewLine(line.seq(), line.stage(), line.text())).toList();
        requireOwned(logs.add(id, request.workerId(), request.attempt(), lines) ? 1 : 0);
    }

    @PostMapping("/runs/{id}/complete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void complete(@PathVariable UUID id, @Valid @RequestBody CompleteRequest request) {
        RunStatus status = request.succeeded() ? RunStatus.SUCCEEDED : RunStatus.FAILED;
        String reason = request.succeeded() ? null : request.failureReason();
        requireOwned(runs.finish(id, request.workerId(), request.attempt(), status.name(), reason));
    }

    private static void requireOwned(int rowsChanged) {
        if (rowsChanged == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This worker no longer owns the run");
        }
    }
}
