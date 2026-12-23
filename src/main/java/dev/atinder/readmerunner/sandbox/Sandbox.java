package dev.atinder.readmerunner.sandbox;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * One run's sandbox. Each stage is a new gVisor container; only the /workspace volume carries over.
 * Closing it deletes everything.
 */
public class Sandbox implements AutoCloseable {

    enum Network {
        /** Only the approved sites, through the proxy. */
        INSTALL("rr-install"),
        NONE("none");

        private final String dockerName;

        Network(String dockerName) {
            this.dockerName = dockerName;
        }
    }

    enum End {
        EXITED, ANSWERED, OUT_OF_TIME, CANCELLED
    }

    /** output holds only the last part of what the stage printed. */
    record StageResult(End end, int exitCode, String output) {

        boolean ok() {
            return end == End.ANSWERED || end == End.EXITED && exitCode == 0;
        }
    }

    static final String LABEL = "readme-runner";
    private static final String PROXY = "http://172.30.0.2:3128";
    private static final int OUTPUT_LIMIT = 8_000;

    // curl accepts any HTTP response, even a 404: many APIs have nothing at "/".
    private static final String ANSWERS = "for p in 3000 8080 8000 5000 5173 4200 4000 8888 80;"
            + " do curl -s -o /dev/null -m 2 http://localhost:$p && echo $p && exit 0; done; exit 1";

    private final Docker docker;
    private final String name;
    private final long deadline;
    private volatile boolean cancelled;

    public Sandbox(Docker docker, String name, Duration limit) {
        this.docker = docker;
        this.name = name;
        this.deadline = System.nanoTime() + limit.toNanos();
        docker.run("volume", "create", "--label", LABEL, "--opt", "size=5g", name);
        // A new volume belongs to root. This fixed command runs before any repo code exists.
        docker.run("run", "--rm", "--network", "none", "--entrypoint", "chown", "--volume", name + ":/workspace",
                Language.GIT_IMAGE, "1000:1000", "/workspace");
    }

    /** Stops the current stage and refuses new ones. Safe to call from another thread. */
    public void cancel() {
        cancelled = true;
    }

    /** Runs a shell script in a new container, until it exits, answers on a port, or time runs out. */
    StageResult stage(String image, Network network, boolean waitForAnswer, String folder, Map<String, String> env,
            String script, Consumer<String> onLine) {
        Process process = docker.start(command(image, network, folder, env, script));
        StringBuilder output = new StringBuilder();
        Thread reader = Thread.ofVirtual().start(() -> read(process, output, onLine));
        try {
            End end = null;
            while (end == null) {
                if (process.waitFor(waitForAnswer ? 2_000 : 500, TimeUnit.MILLISECONDS)) {
                    end = End.EXITED;
                } else if (cancelled) {
                    end = End.CANCELLED;
                } else if (System.nanoTime() > deadline) {
                    end = End.OUT_OF_TIME;
                } else if (waitForAnswer) {
                    Optional<String> port = docker.output(30, "exec", name, "sh", "-c", ANSWERS);
                    if (port.isPresent()) {
                        end = End.ANSWERED;
                        onLine.accept("The app answered on port " + port.get().strip() + ".");
                    }
                }
            }
            if (end != End.EXITED) {
                stop(process);
            }
            reader.join(Duration.ofSeconds(5));
            synchronized (output) {
                if (end == End.EXITED && process.exitValue() == 125) {
                    // 125 means docker couldn't start the container, so nothing in the repo ran.
                    throw new IllegalStateException("The sandbox didn't start: " + output);
                }
                return new StageResult(end, end == End.EXITED ? process.exitValue() : -1, output.toString());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        }
    }

    private List<String> command(String image, Network network, String folder, Map<String, String> env,
            String script) {
        List<String> args = new ArrayList<>(List.of("run", "--rm", "--pull", "never",
                "--name", name, "--label", LABEL,
                "--runtime", "runsc",
                "--network", network.dockerName,
                "--cpus", "1", "--memory", "1g", "--memory-swap", "1g", "--pids-limit", "512",
                "--user", "1000:1000", "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
                "--read-only", "--tmpfs", "/tmp:size=256m,mode=1777",
                "--log-driver", "none",
                // nocopy, or Docker gives an empty volume back to root.
                "--volume", name + ":/workspace:nocopy", "--workdir", folder,
                "--env", "HOME=/workspace/home", "--env", "PORT=3000",
                // Without a terminal, most tools leave out their colours.
                "--env", "FORCE_COLOR=1", "--env", "CLICOLOR_FORCE=1",
                "--env", "PYTHONUNBUFFERED=1"));
        // Java ignores HOME and HTTPS_PROXY, so it needs its own settings.
        String java = "-Duser.home=/workspace/home";
        if (network == Network.INSTALL) {
            args.addAll(List.of("--env", "HTTPS_PROXY=" + PROXY, "--env", "https_proxy=" + PROXY,
                    "--env", "MAVEN_ARGS=-Daether.connector.http.useSystemProperties=true -Dstyle.color=always"));
            java += " -Dhttps.proxyHost=172.30.0.2 -Dhttps.proxyPort=3128";
        }
        args.addAll(List.of("--env", "JAVA_TOOL_OPTIONS=" + java));
        env.forEach((key, value) -> args.addAll(List.of("--env", key + "=" + value)));
        // Base64, because quotes and new lines get mangled in Windows command lines.
        args.addAll(List.of("--env", "STAGE=" + Base64.getEncoder().encodeToString(
                script.getBytes(StandardCharsets.UTF_8))));
        args.addAll(List.of("--entrypoint", "sh", image, "-c",
                "echo $STAGE | base64 -d > /tmp/stage.sh; exec sh /tmp/stage.sh"));
        return args;
    }

    /** Repeats, because the container may not exist yet when the first removal runs. */
    private void stop(Process process) throws InterruptedException {
        for (int i = 0; i < 10; i++) {
            docker.succeeds(30, "rm", "--force", "--volumes", name);
            if (process.waitFor(2, TimeUnit.SECONDS)) {
                return;
            }
        }
        process.destroyForcibly();
    }

    /** Reads everything so the program never blocks, passes on the first lines, and remembers the end. */
    private static void read(Process process, StringBuilder output, Consumer<String> onLine) {
        LineSplitter lines = new LineSplitter(onLine);
        char[] buffer = new char[4_096];
        try (Reader in = new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                synchronized (output) {
                    output.append(buffer, 0, read);
                    if (output.length() > OUTPUT_LIMIT) {
                        output.delete(0, output.length() - OUTPUT_LIMIT);
                    }
                }
                lines.add(buffer, read);
            }
        } catch (IOException e) {
            // The container was stopped, so the output ends here.
        }
        lines.finish();
    }

    @Override
    public void close() {
        docker.succeeds(30, "rm", "--force", "--volumes", name);
        docker.succeeds(30, "volume", "rm", "--force", name);
    }
}
