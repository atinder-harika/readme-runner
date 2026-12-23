package dev.atinder.readmerunner.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.atinder.readmerunner.sandbox.Sandbox.Network;

/** Repos with a backend and a frontend, in the real sandbox. Needs: docker compose up -d --wait sandbox-host */
class FullStackTest {

    private static final List<Part> PARTS = List.of(new Part("backend", Language.NODE), new Part("frontend", Language.NODE));

    private final Docker docker = new Docker("docker exec rr-sandbox-host docker");
    private final String name = "stack-" + UUID.randomUUID();
    private final Sandbox sandbox = new Sandbox(docker, name, Duration.ofSeconds(60));
    private final List<String> logs = new CopyOnWriteArrayList<>();

    @AfterEach
    void nothingIsLeft() {
        sandbox.close();
        assertThat(docker.output(10, "ps", "--all", "--format", "{{.Names}}").orElseThrow()).doesNotContain(name);
        assertThat(docker.output(10, "network", "ls", "--format", "{{.Name}}").orElseThrow()).doesNotContain(name);
        assertThat(docker.succeeds(10, "volume", "inspect", name)).isFalse();
    }

    @Test
    void bothRunAtTheSameTimeWithADatabaseAndWithoutInternet() {
        String problem = run(true, """
                const net = require('net');
                const reach = (what, host, port) => {
                  const s = net.connect({ host, port, timeout: 3000 }, () => { console.log('REACHED ' + what); s.destroy(); });
                  s.on('error', () => console.log('NO ' + what)).on('timeout', () => { console.log('NO ' + what); s.destroy(); });
                };
                reach('database', process.env.PGHOST, 5432);
                reach('internet', '1.1.1.1', 443);
                reach('proxy', '172.30.0.2', 3128);
                require('http').createServer((q, a) => a.end('hi')).listen(3000);
                setTimeout(() => console.log('STILL UP AFTER 8 SECONDS'), 8000);
                """, "setTimeout(() => require('http').createServer((q, a) => a.end('hi')).listen(5173), 9000);");

        assertThat(problem).isNull();
        assertThat(logs).contains("[backend] $ npm run dev", "[backend] REACHED database", "[backend] NO internet",
                "[backend] NO proxy", "[backend] STILL UP AFTER 8 SECONDS",
                "[backend] The app answered on port 3000.", "[frontend] The app answered on port 5173.");
    }

    @Test
    void oneBrokenPartStopsTheOtherAndIsNamed() {
        long start = System.nanoTime();
        String problem = run(false, "setTimeout(() => process.exit(3), 1000);", "setInterval(() => {}, 1000);");

        assertThat(problem).isEqualTo("[backend] It installed, but stopped with exit code 3 when we ran it.");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(45));
    }

    private String run(boolean needsDatabase, String backend, String frontend) {
        new RunExecutor(docker).prepareImages();
        sandbox.stage(Language.GIT_IMAGE, Network.NONE, false, "/workspace", Map.of("BACKEND", backend.replace("\n", " "),
                "FRONTEND", frontend), """
                mkdir -p home repo/backend repo/frontend
                cd repo
                echo "$BACKEND" > backend/app.js
                echo "$FRONTEND" > frontend/app.js
                echo '{"scripts":{"dev":"node app.js"}}' | tee backend/package.json > frontend/package.json
                """, line -> { });
        return RunExecutor.installAndRun(sandbox, PARTS, needsDatabase, true, l -> l.install, l -> l.run,
                (stage, line) -> logs.add(line));
    }
}
