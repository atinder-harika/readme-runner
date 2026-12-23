package dev.atinder.readmerunner;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Frees runs whose worker stopped renewing its lease. */
@Component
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
