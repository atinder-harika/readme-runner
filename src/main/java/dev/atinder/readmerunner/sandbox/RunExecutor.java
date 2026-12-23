package dev.atinder.readmerunner.sandbox;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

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
        pull(Language.GIT_IMAGE);
        pullScanners();
        for (Language language : Language.values()) {
            pull(language.image);
        }
    }

    /** Stops containers a crashed worker left running, and deletes their files. */
    void removeLeftovers() {
        // shortcut: assumes one worker per Docker host, give each worker its own label to run more.
        for (String container : docker.lines("ps", "--all", "--quiet", "--filter", "label=" + Sandbox.LABEL)) {
            docker.run("rm", "--force", "--volumes", container);
        }
        for (String volume : docker.lines("volume", "ls", "--quiet", "--filter", "label=" + Sandbox.LABEL)) {
            docker.run("volume", "rm", "--force", volume);
        }
    }

    void pullScanners() {
        pull(Scanner.OSV_IMAGE);
        pull(Scanner.GITLEAKS_IMAGE);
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

        StageResult files = sandbox.stage(Language.GIT_IMAGE, Network.NONE, false, REPO, Map.of(), "ls -1A | head -n 500",
                line -> { });
        Set<String> names = Arrays.stream(files.output().split("\n")).collect(Collectors.toSet());
        Optional<Language> detected = Language.detect(names);
        if (detected.isEmpty()) {
            return new RunResult(reason("We support Node, Python and Java for now.", files), List.of());
        }
        Language language = detected.get();
        log.info("Detected {}", language.label);
        logs.add("clone", "Found " + language.files.stream().filter(names::contains).findFirst().orElseThrow()
                + ", so this is a " + language.label + " project.");

        List<Finding> findings = new Scanner(sandbox, REPO, logs).scan();

        String problem = null;
        if (start != null) {
            problem = installAndRun(sandbox, language, language.installWith(steps), language.runWith(start), logs);
            if (problem == null || problem.equals(OUT_OF_TIME)) {
                return new RunResult(problem, findings);
            }
            logs.add("install", "The README's steps didn't work. Trying the usual " + language.label + " steps.");
        }
        return new RunResult(installAndRun(sandbox, language, language.install, language.run, logs), findings);
    }

    /** Returns null when it worked, or what went wrong. */
    private static String installAndRun(Sandbox sandbox, Language language, String install, String run, RunLog logs) {
        StageResult installed = sandbox.stage(language.image, Network.INSTALL, false, REPO, Map.of(), install,
                line -> logs.add("install", line));
        if (!installed.ok()) {
            return reason("Installing the " + language.label + " project failed (exit code " + installed.exitCode() + ").",
                    installed);
        }
        StageResult ran = sandbox.stage(language.image, Network.NONE, true, REPO, Map.of(), run,
                line -> logs.add("run", line));
        if (ran.ok()) {
            return null;
        }
        if (NEEDS_INTERNET.matcher(ran.output()).find()) {
            return reason("Installed fine, but it needs the internet to run, and the sandbox is offline.", ran);
        }
        return reason("It installed, but stopped with exit code " + ran.exitCode() + " when we ran it.", ran);
    }

    private static String reason(String reason, StageResult stage) {
        log.info("{} Last output:\n{}", reason, stage.output());
        return stage.end() == End.OUT_OF_TIME ? OUT_OF_TIME : reason;
    }
}
