package dev.atinder.readmerunner.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import dev.atinder.readmerunner.sandbox.Sandbox.Network;
import dev.atinder.readmerunner.sandbox.Scanner.Finding;

/** Runs the real scanners. Needs: docker compose up -d --wait sandbox-host */
class ScannerTest {

    private final Docker docker = new Docker("docker exec rr-sandbox-host docker");
    private final List<String> logs = new ArrayList<>();

    @Test
    void findsAnOldDependencyAndALeakedKeyWithoutShowingTheKey() {
        // In two parts, or GitHub would refuse this file for containing a key.
        String key = "ghp_" + "1234567890abcdefghijklmnopqrstuvAB12";
        List<Finding> found = scan("echo 'django==2.0' > requirements.txt; echo 'token = " + key + "' > app.py");

        assertThat(found).anySatisfy(f -> {
            assertThat(f.tool()).isEqualTo("osv-scanner");
            assertThat(f.severity()).isEqualTo("CRITICAL");
            assertThat(f.description()).startsWith("django 2.0 has ");
        }).anySatisfy(f -> assertThat(f.description()).isEqualTo("Possible github-pat left in app.py, line 1"));
        assertThat(found.toString() + logs).doesNotContain(key);
    }

    @Test
    void aRepoWithNothingToScanIsFine() {
        assertThat(scan("echo hello > README.md")).isEmpty();
        assertThat(logs).contains("No dependency list to check.").noneMatch(line -> line.contains("didn't finish"));
    }

    @Test
    void severityFollowsTheScore() {
        assertThat(Scanner.severity(9.8)).isEqualTo("CRITICAL");
        assertThat(Scanner.severity(7)).isEqualTo("HIGH");
        assertThat(Scanner.severity(4)).isEqualTo("MEDIUM");
        assertThat(Scanner.severity(0.1)).isEqualTo("LOW");
        assertThat(Scanner.severity(0)).isEqualTo("MEDIUM");
    }

    private List<Finding> scan(String setup) {
        new RunExecutor(docker).prepareImages();
        try (Sandbox sandbox = new Sandbox(docker, "scan-" + UUID.randomUUID(), Duration.ofSeconds(90))) {
            sandbox.stage(Language.GIT_IMAGE, Network.NONE, false, "/workspace", Map.of(),
                    "mkdir home repo; cd repo; " + setup, line -> { });
            return new Scanner(sandbox, "/workspace/repo", (stage, line) -> logs.add(line)).scan();
        }
    }
}
