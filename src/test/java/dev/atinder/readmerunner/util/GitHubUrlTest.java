package dev.atinder.readmerunner.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GitHubUrlTest {

    @ParameterizedTest
    @ValueSource(strings = { "https://github.com/owner/my.repo_1", "https://github.com/owner/my.repo_1.git" })
    void acceptsRepoUrlsAndStripsDotGit(String url) {
        assertThat(GitHubUrl.normalize(url)).contains("https://github.com/owner/my.repo_1");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "http://github.com/owner/repo",
            "https://github.com/owner",
            "https://github.com/owner/repo/blob/main/README.md",
            "https://github.com/owner/..",
            "https://github.com/owner/.git",
            "https://github.com/-owner/repo",
            "https://github.com/owner/repo?x=1",
            "https://github.com/owner/repo\n",
            "https://github.com/owner/repo;rm -rf",
            "https://github.com.evil.com/owner/repo",
            "https://github.com@evil.com/owner/repo",
            "https://gitlab.com/owner/repo" })
    void refusesEverythingElse(String url) {
        assertThat(GitHubUrl.normalize(url)).isEmpty();
    }
}
