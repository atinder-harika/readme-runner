package dev.atinder.readmerunner.service;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Semaphore;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import dev.atinder.readmerunner.entity.Run;
import dev.atinder.readmerunner.entity.RunStatus;
import dev.atinder.readmerunner.repository.LogRepository;
import dev.atinder.readmerunner.repository.LogRepository.Line;
import dev.atinder.readmerunner.repository.RunRepository;

/** Sends a run's log lines to a browser as they arrive, then one "done" event. */
@Service
@Profile("!worker")
public class LogStreamer {

    public record Done(RunStatus status, String failureReason) {
    }

    private static final int BATCH = 500;

    private final RunRepository runs;
    private final LogRepository logs;
    // shortcut: each viewer asks the database twice a second, use LISTEN/NOTIFY past a few hundred viewers.
    private final Semaphore viewers = new Semaphore(200);

    public LogStreamer(RunRepository runs, LogRepository logs) {
        this.runs = runs;
        this.logs = logs;
    }

    /** lastId is the last line the browser already has. It sends that by itself when it reconnects. */
    public SseEmitter stream(UUID runId, long lastId) {
        if (!viewers.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Too many people are watching runs");
        }
        SseEmitter emitter = new SseEmitter(0L);
        Thread.ofVirtual().name("logs-" + runId).start(() -> {
            try {
                send(emitter, runId, lastId);
                emitter.complete();
            } catch (IOException | IllegalStateException e) {
                // The browser is gone.
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                emitter.completeWithError(e);
            } finally {
                viewers.release();
            }
        });
        return emitter;
    }

    private void send(SseEmitter emitter, UUID runId, long lastId) throws IOException, InterruptedException {
        for (int quiet = 0;;) {
            // Read before the lines: the worker sends its last lines before it finishes the run.
            Run run = runs.findById(runId).orElseThrow();
            List<Line> lines = logs.after(runId, lastId, BATCH);
            for (Line line : lines) {
                emitter.send(SseEmitter.event().id(Long.toString(line.id())).name("line").data(line));
                lastId = line.id();
            }
            if (lines.size() == BATCH) {
                continue;
            }
            if (run.getStatus() == RunStatus.SUCCEEDED || run.getStatus() == RunStatus.FAILED) {
                emitter.send(SseEmitter.event().name("done").data(new Done(run.getStatus(), run.getFailureReason())));
                return;
            }
            quiet = lines.isEmpty() ? quiet + 1 : 0;
            if (quiet % 20 == 1) {
                // Every 10 quiet seconds. This is also how we notice that the browser is gone.
                emitter.send(SseEmitter.event().name("status").data(run.getStatus()));
            }
            Thread.sleep(500);
        }
    }
}
