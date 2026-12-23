package dev.atinder.readmerunner.controller;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import dev.atinder.readmerunner.entity.Run;
import dev.atinder.readmerunner.entity.RunStatus;
import dev.atinder.readmerunner.repository.FindingRepository;
import dev.atinder.readmerunner.repository.FindingRepository.Finding;
import dev.atinder.readmerunner.repository.RunRepository;
import dev.atinder.readmerunner.service.GitHubClient;
import dev.atinder.readmerunner.service.GitHubClient.Repo;
import dev.atinder.readmerunner.service.LogStreamer;
import dev.atinder.readmerunner.service.VisitorLimit;
import dev.atinder.readmerunner.util.GitHubUrl;

@RestController
@Profile("!worker")
@RequestMapping("/runs")
public class RunController {

    record StartRequest(@NotNull String repoUrl) {
    }

    record StartResponse(UUID id) {
    }

    record RunResponse(UUID id, String repoUrl, RunStatus status, String failureReason,
            List<Finding> findings) {
    }

    private static final int RUNS_PER_DAY = 20;
    private static final long MAX_SIZE_KB = 500_000;

    private final RunRepository runs;
    private final FindingRepository findings;
    private final LogStreamer logs;
    private final GitHubClient github;
    private final VisitorLimit limit;

    public RunController(RunRepository runs, FindingRepository findings, LogStreamer logs, GitHubClient github,
            VisitorLimit limit) {
        this.runs = runs;
        this.findings = findings;
        this.logs = logs;
        this.github = github;
        this.limit = limit;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    StartResponse start(@Valid @RequestBody StartRequest request, HttpServletRequest http) {
        String repoUrl = GitHubUrl.normalize(request.repoUrl())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Use a URL like https://github.com/owner/repo"));
        String[] name = GitHubUrl.ownerAndName(repoUrl);
        Repo repo = github.find(name[0], name[1]);
        if (repo.sizeKb() > MAX_SIZE_KB) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That repo is over 500 MB, which is too big for us");
        }
        Principal user = http.getUserPrincipal();
        limit.use("run", user == null ? http.getRemoteAddr() : "GitHub user " + user.getName(), RUNS_PER_DAY);
        return new StartResponse(runs.save(new Run(repo.url(), repo.sha())).getId());
    }

    @GetMapping("/{id}")
    RunResponse get(@PathVariable UUID id) {
        return runs.findById(id)
                .map(run -> new RunResponse(run.getId(), run.getRepoUrl(), run.getStatus(), run.getFailureReason(),
                        findings.of(id)))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @GetMapping("/{id}/logs")
    SseEmitter logs(@PathVariable UUID id, @RequestHeader(name = "Last-Event-ID", defaultValue = "0") long lastId) {
        if (!runs.existsById(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return logs.stream(id, lastId);
    }
}
