package dev.atinder.readmerunner.service;

import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import dev.atinder.readmerunner.repository.RunRepository;

/** Frees runs whose worker stopped renewing its lease. */
@Component
@Profile("!worker")
public class Reaper {

    private final RunRepository runs;

    public Reaper(RunRepository runs) {
        this.runs = runs;
    }

    @Scheduled(fixedRate = 10_000)
    public void reap() {
        runs.requeueExpired();
        runs.failExpired();
    }
}
