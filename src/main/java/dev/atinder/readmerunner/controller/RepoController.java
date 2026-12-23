package dev.atinder.readmerunner.controller;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import dev.atinder.readmerunner.service.GitHubClient;
import dev.atinder.readmerunner.service.GitHubClient.Repo;

@RestController
@Profile("!worker")
public class RepoController {

    /** codeFile is a source file the page can show while people wait. */
    record RepoResponse(String name, String description, int stars, long sizeKb, String sha, String language,
            String codeFile) {
    }

    private final GitHubClient github;

    public RepoController(GitHubClient github) {
        this.github = github;
    }

    @GetMapping("/repos/{owner}/{name}")
    RepoResponse get(@PathVariable String owner, @PathVariable String name) {
        Repo repo = github.find(owner, name);
        String codeFile = repo.files().stream()
                .filter(f -> f.matches(".*\\.(js|jsx|ts|tsx|py|java)") && !f.matches(".*(test|config|\\.min\\.).*"))
                .findFirst().orElse(null);
        return new RepoResponse(repo.name(), repo.description(), repo.stars(), repo.sizeKb(), repo.sha(),
                repo.language() == null ? null : repo.language().label(), codeFile);
    }
}
