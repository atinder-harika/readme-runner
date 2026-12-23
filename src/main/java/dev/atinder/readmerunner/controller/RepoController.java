package dev.atinder.readmerunner.controller;

import java.util.stream.Collectors;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import dev.atinder.readmerunner.repository.PlanRepository.Plan;
import dev.atinder.readmerunner.service.GitHubClient;
import dev.atinder.readmerunner.service.GitHubClient.Repo;
import dev.atinder.readmerunner.service.Planner;

@RestController
@Profile("!worker")
public class RepoController {

    /** codeFile is a source file the page can show while people wait. */
    record RepoResponse(String name, String description, int stars, long sizeKb, String sha, String language,
            String codeFile) {
    }

    private final GitHubClient github;
    private final Planner planner;

    public RepoController(GitHubClient github, Planner planner) {
        this.github = github;
        this.planner = planner;
    }

    /** Separate from the facts, because the first answer for a repo takes a few seconds. 204 when there's no plan. */
    @GetMapping("/repos/{owner}/{name}/plan")
    ResponseEntity<Plan> plan(@PathVariable String owner, @PathVariable String name, HttpServletRequest http) {
        return planner.plan(github.find(owner, name), http.getRemoteAddr())
                .map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping("/repos/{owner}/{name}")
    RepoResponse get(@PathVariable String owner, @PathVariable String name) {
        Repo repo = github.find(owner, name);
        String codeFile = repo.files().stream()
                .filter(f -> f.matches(".*\\.(js|jsx|ts|tsx|py|java)") && !f.matches(".*(test|config|\\.min\\.).*"))
                .findFirst().orElse(null);
        return new RepoResponse(repo.name(), repo.description(), repo.stars(), repo.sizeKb(), repo.sha(),
                repo.parts().isEmpty() ? null : repo.parts().stream()
                        .map(part -> (part.folder().isEmpty() ? "" : part.folder() + ": ") + part.language().label())
                        .collect(Collectors.joining(", ")),
                codeFile);
    }
}
