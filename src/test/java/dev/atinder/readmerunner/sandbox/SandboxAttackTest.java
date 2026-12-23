package dev.atinder.readmerunner.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.atinder.readmerunner.sandbox.Sandbox.End;
import dev.atinder.readmerunner.sandbox.Sandbox.Network;
import dev.atinder.readmerunner.sandbox.Sandbox.StageResult;

/** Attacks the real sandbox. Needs: docker compose up -d --wait sandbox-host */
class SandboxAttackTest {

    private final Docker docker = new Docker("docker exec rr-sandbox-host docker");
    private final String name = "attack-" + UUID.randomUUID();
    private Sandbox sandbox;

    @BeforeEach
    void open() {
        sandbox = new Sandbox(docker, name, Duration.ofSeconds(60));
    }

    @AfterEach
    void everythingIsDeletedAndTheHostStillWorks() {
        sandbox.close();
        assertThat(docker.succeeds(10, "container", "inspect", name)).isFalse();
        assertThat(docker.succeeds(10, "volume", "inspect", name)).isFalse();
        assertThat(docker.succeeds(10, "info")).isTrue();
    }

    @Test
    void codeTalksToGvisorNotTheRealKernel() {
        assertThat(run("uname -r").output()).contains("gvisor");
    }

    @Test
    void forkBombStopsAtTheProcessLimit() {
        // 1000 fit in 1 GB, so only the process limit can stop this. gVisor uses about two host processes for each one.
        StageResult result = run("""
                i=0
                while [ $i -lt 1000 ]; do sleep 30 & i=$((i+1)); done
                echo STARTED-ALL
                """);

        assertThat(result.output()).doesNotContain("STARTED-ALL");
        assertThat(result.ok()).isFalse();
    }

    @Test
    void memoryBombIsKilled() {
        StageResult result = run("dd if=/dev/zero of=/dev/null bs=1500M count=1 && echo GOT-MEMORY");

        assertThat(result.output()).doesNotContain("GOT-MEMORY");
        assertThat(result.ok()).isFalse();
    }

    @Test
    void diskBombStopsAtFiveGigabytes() {
        // fsync, because unwritten file data counts as memory and would hit the 1 GB memory limit first.
        StageResult result = run("""
                i=0
                while [ $i -lt 100 ] && dd if=/dev/zero of=/workspace/big$i bs=16M count=4 conv=fsync 2>/tmp/err; do
                  i=$((i+1))
                done
                grep 'No space' /tmp/err
                du -sm /workspace
                """);

        assertThat(result.output()).contains("No space left on device").containsPattern("51[0-2]\\d\\s+/workspace");
    }

    @Test
    void runStageHasNoNetwork() {
        StageResult result = run("""
                ip -o addr | grep -v ' lo ' | grep inet && echo HAS-ADDRESS
                nc -z -w 2 1.1.1.1 443 && echo REACHED
                nc -z -w 2 172.30.0.2 3128 && echo REACHED-PROXY
                echo FINISHED
                """);

        assertThat(result.output()).contains("FINISHED").doesNotContain("REACHED", "HAS-ADDRESS");
    }

    @Test
    void installStageReachesOnlyApprovedSites() {
        StageResult result = sandbox.stage(Language.GIT_IMAGE, Network.INSTALL, false, "/workspace", Map.of(), """
                nc -z -w 2 172.30.0.2 3128 && echo PROXY-UP
                git ls-remote https://github.com/octocat/Hello-World HEAD >/dev/null && echo GITHUB-OK
                for url in https://example.com https://169.254.169.254 https://github.com:22 https://github.com.example.com; do
                  git ls-remote $url 2>&1 | grep -q 'CONNECT tunnel failed, response 403' && echo "REFUSED $url"
                done
                for host in '1.1.1.1 443' '169.254.169.254 80' '172.30.0.1 22' '172.17.0.1 2375'; do
                  nc -z -w 2 $host && echo "REACHED $host"
                done
                echo FINISHED
                """, line -> { });

        assertThat(result.output()).contains("PROXY-UP", "GITHUB-OK", "REFUSED https://example.com",
                "REFUSED https://169.254.169.254", "REFUSED https://github.com:22", "REFUSED https://github.com.example.com",
                "FINISHED").doesNotContain("REACHED");
    }

    @Test
    void onlyTheWorkspaceIsWritable() {
        StageResult result = run("""
                grep ' / ' /proc/mounts | grep -qE '[ ,]ro[ ,]' && echo ROOT-IS-READ-ONLY
                for f in /x /etc/x /usr/bin/x /root/x /var/x; do touch $f 2>/dev/null && echo "WROTE $f"; done
                touch /workspace/x && echo WORKSPACE-OK
                """);

        assertThat(result.output()).contains("ROOT-IS-READ-ONLY", "WORKSPACE-OK").doesNotContain("WROTE");
    }

    @Test
    void codeCannotBecomeRoot() {
        StageResult result = run("""
                id -u
                grep CapEff /proc/self/status
                grep CapBnd /proc/self/status
                su -c 'echo BECAME-ROOT' 2>&1
                mount -t tmpfs none /mnt 2>/dev/null && echo MOUNTED
                ls /var/run/docker.sock 2>/dev/null && echo DOCKER-SOCKET
                echo FINISHED
                """);

        assertThat(result.output()).startsWith("1000\n").containsPattern("CapEff:\\s+0+\\n")
                .containsPattern("CapBnd:\\s+0+\\n").contains("FINISHED")
                .doesNotContain("BECAME-ROOT", "MOUNTED", "DOCKER-SOCKET");
    }

    @Test
    void noSecretsInside() {
        assertThat(run("env").output()).contains("HOME=/workspace/home")
                .doesNotContainIgnoringCase("token", "password", "secret", "api_key", "aws_");
    }

    @Test
    void endlessOutputAndEndlessTimeAreCutOff() {
        try (Sandbox shortLived = new Sandbox(docker, name + "-short", Duration.ofSeconds(8))) {
            StageResult result = shortLived.stage(Language.GIT_IMAGE, Network.NONE, false, "/workspace", Map.of(), "yes",
                    line -> { });

            assertThat(result.end()).isEqualTo(End.OUT_OF_TIME);
            assertThat(result.output().length()).isLessThanOrEqualTo(8_000);
        }
    }

    @Test
    void aSandboxThatCannotStartIsAnErrorNotAFailedRepo() {
        assertThatThrownBy(() -> sandbox.stage("no-such-image", Network.NONE, false, "/workspace", Map.of(), "true", line -> { }))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("didn't start");
    }

    @Test
    void preparingTheHostRemovesWhatACrashedWorkerLeft() throws Exception {
        Thread.ofVirtual().start(() -> run("sleep 50"));
        while (!docker.succeeds(10, "container", "inspect", name)) {
            Thread.sleep(200);
        }

        new RunExecutor(docker).removeLeftovers();

        assertThat(docker.succeeds(10, "container", "inspect", name)).isFalse();
        assertThat(docker.succeeds(10, "volume", "inspect", name)).isFalse();
    }

    @Test
    void cancelStopsTheContainer() throws Exception {
        Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(3_000);
            } catch (InterruptedException e) {
                return;
            }
            sandbox.cancel();
        });

        assertThat(run("sleep 50").end()).isEqualTo(End.CANCELLED);
        assertThat(docker.succeeds(10, "container", "inspect", name)).isFalse();
    }

    private StageResult run(String script) {
        return sandbox.stage(Language.GIT_IMAGE, Network.NONE, false, "/workspace", Map.of(), script, line -> { });
    }
}
