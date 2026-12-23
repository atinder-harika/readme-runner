package dev.atinder.readmerunner.sandbox;

import java.time.Duration;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import dev.atinder.readmerunner.sandbox.Sandbox.End;
import dev.atinder.readmerunner.sandbox.Sandbox.Network;
import dev.atinder.readmerunner.sandbox.Sandbox.StageResult;
import dev.atinder.readmerunner.sandbox.Scanner.Finding;

/** Takes a repo through clone, install and run. */
@Component
@Profile("worker")
public class RunExecutor {

    /** failureReason is null when the repo worked. */
    public record RunResult(String failureReason, List<Finding> findings) {

        public boolean succeeded() {
            return failureReason == null;
        }
    }

    private static final Logger log = LoggerFactory.getLogger(RunExecutor.class);
    private static final Duration TIME_LIMIT = Duration.ofMinutes(10);
    private static final String OUT_OF_TIME = "Reached the 10 minute sandbox limit, which saves computing power. "
            + "I'm kinda homeless, I need this money!";
    private static final String REPO = "/workspace/repo";

    private static final Pattern NEEDS_INTERNET = Pattern.compile("ENOTFOUND|EAI_AGAIN|ENETUNREACH|UnknownHostException"
            + "|Temporary failure in name resolution|Name or service not known|Network is unreachable");

    private static final String NEEDS_POSTGRES = "NEEDS-POSTGRES";
    private static final String NEEDS_NEWEST_JAVA = "NEEDS-NEWEST-JAVA";
    /** Lists the files that tell us what a repo is, and whether they mention PostgreSQL or a Java above 21. */
    private static final String LOOK = """
            look() {
              find . -maxdepth 2 -type f ! -path './.*/*' \\( -name pom.xml -o -name gradlew -o -name build.gradle \\
                -o -name build.gradle.kts -o -name requirements.txt -o -name pyproject.toml -o -name package.json \\) "$@"
            }
            look | sed 's|^[.]/||' | sort | head -n 200
            look -exec grep -liE 'postgres|psycopg|asyncpg|"pg"' {} + | grep -q . && echo %s
            look -exec grep -lE '(java[.]version|release|source|target)>2[2-9]|of[(]2[2-9][)]|VERSION_2[2-9]' {} + \\
              | grep -q . && echo %s
            true
            """.formatted(NEEDS_POSTGRES, NEEDS_NEWEST_JAVA);

    private final Docker docker;

    public RunExecutor(Docker docker) {
        this.docker = docker;
    }

    public Sandbox open(String name) {
        return new Sandbox(docker, name, TIME_LIMIT);
    }

    /** Cleans up and downloads the images first, so runs don't spend their time limit on it. */
    public void prepareHost() {
        removeLeftovers();
        prepareImages();
    }

    void prepareImages() {
        pull(Language.GIT_IMAGE);
        pull(Language.OLDER_JAVA_IMAGE);
        pull(Sandbox.DATABASE_IMAGE);
        pull(Scanner.OSV_IMAGE);
        pull(Scanner.GITLEAKS_IMAGE);
        for (Language language : Language.values()) {
            pull(language.image);
        }
    }

    /** Stops containers a crashed worker left running, and deletes their files. */
    void removeLeftovers() {
        for (String container : docker.lines("ps", "--all", "--quiet", "--filter", "label=" + Sandbox.LABEL)) {
            docker.run("rm", "--force", "--volumes", container);
        }
        for (String volume : docker.lines("volume", "ls", "--quiet", "--filter", "label=" + Sandbox.LABEL)) {
            docker.run("volume", "rm", "--force", volume);
        }
        for (String network : docker.lines("network", "ls", "--quiet", "--filter", "label=" + Sandbox.LABEL)) {
            docker.run("network", "rm", network);
        }
    }

    private void pull(String image) {
        if (!docker.succeeds(10, "image", "inspect", image) && !docker.succeeds(600, "pull", "--quiet", image)) {
            throw new IllegalStateException("Could not download " + image);
        }
    }

    /** steps and start come from the README, and start is null when we have no plan for the repo. */
    public RunResult execute(Sandbox sandbox, String repoUrl, String commitSha, List<String> steps, String start,
            RunLog logs) {
        StageResult clone = sandbox.stage(Language.GIT_IMAGE, Network.INSTALL, false, "/workspace",
                Map.of("REPO_URL", repoUrl, "COMMIT", commitSha, "GIT_TERMINAL_PROMPT", "0"),
                """
                        set -e
                        mkdir home repo
                        echo "$ git clone $REPO_URL"
                        cd repo
                        git init -q -b main
                        git remote add origin "$REPO_URL"
                        git fetch -q --depth 1 origin "$COMMIT"
                        git checkout -q FETCH_HEAD
                        """,
                line -> logs.add("clone", line));
        if (!clone.ok()) {
            return new RunResult(reason("Couldn't download the repo. Is it public?", clone), List.of());
        }

        StageResult files = sandbox.stage(Language.GIT_IMAGE, Network.NONE, false, REPO, Map.of(), LOOK, line -> { });
        List<String> paths = files.output().lines().toList();
        List<Part> parts = Part.find(paths);
        if (parts.isEmpty()) {
            return new RunResult(reason("We support Node, Python and Java for now.", files), List.of());
        }
        log.info("Found {}", parts);
        for (Part part : parts) {
            logs.add("clone", (part.folder().isEmpty() ? "This is" : "The " + part.folder() + " folder is") + " a "
                    + part.language().label + " project.");
        }

        List<Finding> findings = new Scanner(sandbox, REPO, logs).scan();
        boolean needsDatabase = paths.contains(NEEDS_POSTGRES);
        boolean newestJava = paths.contains(NEEDS_NEWEST_JAVA);

        // shortcut: README steps are only used for repos with one part, ask Gemini for steps per part to change that.
        if (start != null && parts.size() == 1) {
            Language language = parts.getFirst().language();
            String problem = installAndRun(sandbox, parts, needsDatabase, newestJava, l -> l.installWith(steps),
                    l -> l.runWith(start), logs);
            if (problem == null || problem.equals(OUT_OF_TIME)) {
                return new RunResult(problem, findings);
            }
            logs.add("install", "The README's steps didn't work. Trying the usual " + language.label + " steps.");
            sandbox.resetParts();
        }
        return new RunResult(installAndRun(sandbox, parts, needsDatabase, newestJava, l -> l.install, l -> l.run, logs),
                findings);
    }

    /** Returns null when every part worked, or what went wrong. */
    static String installAndRun(Sandbox sandbox, List<Part> parts, boolean needsDatabase, boolean newestJava,
            Function<Language, String> install, Function<Language, String> run, RunLog logs) {
        for (Part part : parts) {
            StageResult installed = sandbox.stage(part.language().image(newestJava), Network.INSTALL, false,
                    part.folder().isEmpty() ? REPO : REPO + "/" + part.folder(), Map.of(), install.apply(part.language()),
                    line -> logs.add("install", part.tag() + line));
            if (!installed.ok()) {
                return reason(part.tag() + "Installing the " + part.language().label + " project failed (exit code "
                        + installed.exitCode() + ").", installed);
            }
        }
        if (needsDatabase) {
            logs.add("run", "This repo needs PostgreSQL, so we started an empty one for it.");
            sandbox.startDatabase();
        }

        CountDownLatch everyone = new CountDownLatch(parts.size());
        Map<Part, StageResult> results = new LinkedHashMap<>();
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            Map<Part, Future<StageResult>> started = new LinkedHashMap<>();
            for (Part part : parts) {
                started.put(part, threads.submit(() -> sandbox.start(part, part.language().image(newestJava),
                        run.apply(part.language()), line -> logs.add("run", part.tag() + line), everyone)));
            }
            for (Part part : parts) {
                results.put(part, started.get(part).get());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("A part couldn't be started", e.getCause());
        }

        // A part that failed by itself says more than one we stopped because of it.
        return parts.stream().filter(part -> !results.get(part).ok())
                .min(Comparator.comparing(part -> results.get(part).end() == End.CANCELLED))
                .map(part -> whyItFailed(part, results.get(part))).orElse(null);
    }

    private static String whyItFailed(Part part, StageResult ran) {
        if (NEEDS_INTERNET.matcher(ran.output()).find()) {
            return reason(part.tag() + "Installed fine, but it needs the internet to run, and the sandbox is offline.", ran);
        }
        return reason(part.tag() + "It installed, but stopped with exit code " + ran.exitCode() + " when we ran it.", ran);
    }

    private static String reason(String reason, StageResult stage) {
        log.info("{} Last output:\n{}", reason, stage.output());
        return stage.end() == End.OUT_OF_TIME ? OUT_OF_TIME : reason;
    }
}
