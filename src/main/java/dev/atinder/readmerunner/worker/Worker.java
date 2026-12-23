package dev.atinder.readmerunner.worker;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;

import dev.atinder.readmerunner.sandbox.RunExecutor;
import dev.atinder.readmerunner.sandbox.RunExecutor.RunResult;
import dev.atinder.readmerunner.sandbox.Sandbox;
import dev.atinder.readmerunner.worker.ApiClient.Job;

/** Claims one run at a time, keeps its lease alive while the sandbox works, and reports the result. */
@Component
@Profile("worker")
class Worker implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(Worker.class);

    private final ApiClient api;
    private final RunExecutor executor;

    Worker(ApiClient api, RunExecutor executor) {
        this.api = api;
        this.executor = executor;
    }

    @Override
    public void run(String... args) throws InterruptedException {
        executor.prepareHost();
        log.info("Ready for runs");
        while (true) {
            Optional<Job> job = Optional.empty();
            try {
                job = api.claim();
            } catch (RestClientException e) {
                log.warn("Can't reach the API: {}", e.getMessage());
            }
            if (job.isPresent()) {
                work(job.get());
            } else {
                Thread.sleep(2_000);
            }
        }
    }

    void work(Job job) {
        log.info("Run {} attempt {}: {}", job.id(), job.attempt(), job.repoUrl());
        RunResult result;
        LogShipper logs = new LogShipper(api, job);
        try (Sandbox sandbox = executor.open("rr-" + job.id() + "-" + job.attempt());
                ScheduledExecutorService timers = Executors.newScheduledThreadPool(2)) {
            timers.scheduleAtFixedRate(() -> heartbeat(job, sandbox), 10, 10, TimeUnit.SECONDS);
            timers.scheduleWithFixedDelay(logs::flush, 500, 500, TimeUnit.MILLISECONDS);
            try {
                result = executor.execute(sandbox, job.repoUrl(), job.commitSha(), job.install(), job.run(), logs);
            } finally {
                timers.shutdownNow();
            }
        } catch (RuntimeException e) {
            log.error("Run {} broke on our side", job.id(), e);
            result = new RunResult("Something went wrong on our side, not in the repo.", List.of());
        }
        logs.flush();
        try {
            api.complete(job, result);
            log.info("Run {} finished: {}", job.id(), result.succeeded() ? "it works" : result.failureReason());
        } catch (HttpClientErrorException.Conflict e) {
            log.warn("Run {} belongs to another worker now, so this result is dropped", job.id());
        } catch (RestClientException e) {
            log.error("Couldn't report run {}. Its lease will run out and it will be tried again.", job.id(), e);
        }
    }

    private void heartbeat(Job job, Sandbox sandbox) {
        try {
            api.heartbeat(job);
        } catch (HttpClientErrorException.Conflict e) {
            log.warn("Lost run {}, stopping its sandbox", job.id());
            sandbox.cancel();
        } catch (RuntimeException e) {
            // Caught, because an exception here would silently end all later heartbeats.
            log.warn("Heartbeat for run {} failed: {}", job.id(), e.getMessage());
        }
    }
}
