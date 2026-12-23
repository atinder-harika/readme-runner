package dev.atinder.readmerunner.controller;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import dev.atinder.readmerunner.entity.Run;
import dev.atinder.readmerunner.entity.RunStatus;
import dev.atinder.readmerunner.repository.RunRepository;
import dev.atinder.readmerunner.util.GitHubUrl;

@RestController
@Profile("!worker")
@RequestMapping("/runs")
public class RunController {

    record StartRequest(@NotNull String repoUrl) {
    }

    record StartResponse(UUID id) {
    }

    record RunResponse(UUID id, String repoUrl, RunStatus status, String failureReason) {
    }

    private final RunRepository runs;

    public RunController(RunRepository runs) {
        this.runs = runs;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    StartResponse start(@Valid @RequestBody StartRequest request) {
        String repoUrl = GitHubUrl.normalize(request.repoUrl())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Use a URL like https://github.com/owner/repo"));
        return new StartResponse(runs.save(new Run(repoUrl)).getId());
    }

    @GetMapping("/{id}")
    RunResponse get(@PathVariable UUID id) {
        return runs.findById(id)
                .map(run -> new RunResponse(run.getId(), run.getRepoUrl(), run.getStatus(), run.getFailureReason()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}
