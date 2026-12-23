package dev.atinder.readmerunner.sandbox;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Runs the docker command line. */
@Component
@Profile("worker")
public class Docker {

    private final List<String> command;

    public Docker(@Value("${sandbox.docker}") String command) {
        this.command = List.of(command.split(" "));
    }

    Process start(List<String> args) {
        List<String> full = new ArrayList<>(command);
        full.addAll(args);
        try {
            Process process = new ProcessBuilder(full).redirectErrorStream(true).start();
            process.getOutputStream().close();
            return process;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Runs a short docker command and fails loudly if it doesn't work. */
    void run(String... args) {
        if (!succeeds(60, args)) {
            throw new IllegalStateException("docker " + String.join(" ", args) + " failed");
        }
    }

    /** Returns what a short docker command prints, one entry per line. */
    List<String> lines(String... args) {
        Process process = start(List.of(args));
        try (var out = process.inputReader()) {
            List<String> lines = out.readAllLines();
            if (process.waitFor() != 0) {
                throw new IllegalStateException("docker " + String.join(" ", args) + " failed: " + lines);
            }
            return lines;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        }
    }

    boolean succeeds(int timeoutSeconds, String... args) {
        return output(timeoutSeconds, args).isPresent();
    }

    /** Returns what the command printed, or empty if it failed or took too long. */
    Optional<String> output(int timeoutSeconds, String... args) {
        Process process = start(List.of(args));
        CompletableFuture<String> printed = new CompletableFuture<>();
        Thread.ofVirtual().start(() -> printed.complete(readAll(process.getInputStream())));
        try {
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return Optional.empty();
            }
            return process.exitValue() == 0 ? Optional.of(printed.join()) : Optional.empty();
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private static String readAll(InputStream in) {
        try (in) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            // The process was killed, so there is nothing left to read.
            return "";
        }
    }
}
