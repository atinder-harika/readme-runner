package dev.atinder.readmerunner.controller;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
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

import dev.atinder.readmerunner.entity.Run;
import dev.atinder.readmerunner.repository.FindingRepository.Finding;
import dev.atinder.readmerunner.repository.LogRepository;
import dev.atinder.readmerunner.repository.LogRepository.NewLine;
import dev.atinder.readmerunner.repository.PlanRepository;
import dev.atinder.readmerunner.repository.PlanRepository.Plan;
import dev.atinder.readmerunner.repository.RunRepository;
import dev.atinder.readmerunner.service.RunFinisher;

/** What workers call. WorkerTokenInterceptor checks the token first. */
@RestController
@Profile("!worker")
@RequestMapping("/internal")
public class WorkerController {

    record ClaimRequest(@NotBlank String workerId) {
    }

    record ClaimResponse(UUID id, String repoUrl, String commitSha, int attempt, List<String> install,
            String run) {
    }

    record HeartbeatRequest(@NotBlank String workerId, @NotNull Integer attempt) {
    }

    record LogLine(@NotNull Integer seq, @NotBlank String stage, @NotNull @Size(max = 2_000) String text) {
    }

    record LogsRequest(@NotBlank String workerId, @NotNull Integer attempt,
            @NotNull @Size(max = 500) List<@Valid LogLine> lines) {
    }

    record NewFinding(@NotBlank String tool, @Pattern(regexp = "LOW|MEDIUM|HIGH|CRITICAL") @NotNull String severity,
            @NotBlank @Size(max = 1_000) String description) {
    }

    record CompleteRequest(@NotBlank String workerId, @NotNull Integer attempt, @NotNull Boolean succeeded,
            String failureReason, @Size(max = 100) List<@Valid NewFinding> findings) {

        @AssertTrue(message = "a failed run needs a failureReason")
        boolean isReasonGivenWhenFailed() {
            return !Boolean.FALSE.equals(succeeded) || (failureReason != null && !failureReason.isBlank());
        }
    }

    private final RunRepository runs;
    private final LogRepository logs;
    private final PlanRepository plans;
    private final RunFinisher finisher;

    public WorkerController(RunRepository runs, LogRepository logs, PlanRepository plans, RunFinisher finisher) {
        this.runs = runs;
        this.logs = logs;
        this.plans = plans;
        this.finisher = finisher;
    }

    @PostMapping("/jobs/claim")
    ResponseEntity<ClaimResponse> claim(@Valid @RequestBody ClaimRequest request) {
        return runs.claim(request.workerId())
                .map(run -> ResponseEntity.ok(withPlan(run)))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    private ClaimResponse withPlan(Run run) {
        Plan plan = plans.find(run.getRepoUrl(), run.getCommitSha()).orElse(new Plan("", List.of(), null));
        return new ClaimResponse(run.getId(), run.getRepoUrl(), run.getCommitSha(), run.getAttempt(), plan.install(),
                plan.run());
    }

    @PostMapping("/runs/{id}/heartbeat")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void heartbeat(@PathVariable UUID id, @Valid @RequestBody HeartbeatRequest request) {
        requireOwned(runs.heartbeat(id, request.workerId(), request.attempt()) > 0);
    }

    @PostMapping("/runs/{id}/logs")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logs(@PathVariable UUID id, @Valid @RequestBody LogsRequest request) {
        List<NewLine> lines = request.lines().stream()
                .map(line -> new NewLine(line.seq(), line.stage(), line.text())).toList();
        requireOwned(logs.add(id, request.workerId(), request.attempt(), lines));
    }

    @PostMapping("/runs/{id}/complete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void complete(@PathVariable UUID id, @Valid @RequestBody CompleteRequest request) {
        String reason = request.succeeded() ? null : request.failureReason();
        List<Finding> found = request.findings() == null ? List.of() : request.findings().stream()
                .map(f -> new Finding(f.tool(), f.severity(), f.description())).toList();
        requireOwned(finisher.finish(id, request.workerId(), request.attempt(), reason, found));
    }

    private static void requireOwned(boolean owned) {
        if (!owned) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This worker no longer owns the run");
        }
    }
}
