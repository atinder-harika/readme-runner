package dev.atinder.readmerunner.sandbox;

/** Where a run's output goes. */
public interface RunLog {

    void add(String stage, String line);
}
