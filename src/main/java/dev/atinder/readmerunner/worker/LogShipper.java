package dev.atinder.readmerunner.worker;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;

import dev.atinder.readmerunner.sandbox.RunLog;
import dev.atinder.readmerunner.worker.ApiClient.Job;

/** Collects log lines and sends them in batches. Lines that couldn't be sent are tried again. */
class LogShipper implements RunLog {

    record Line(int seq, String stage, String text) {
    }

    static final int MAX_LENGTH = 2_000;
    static final int MAX_BATCH = 500;

    private static final Logger log = LoggerFactory.getLogger(LogShipper.class);
    /** Terminal codes that move the cursor or set titles, and control characters. Colours (ending in m) stay. */
    private static final Pattern UNWANTED = Pattern.compile(
            "\u001b\\[[0-9;?]*[A-Za-ln-z]|\u001b\\][^\u0007]*\u0007?|\u001b(?!\\[[0-9;]*m)|[\\x00-\\x08\\x0b-\\x1a\\x1c-\\x1f\\x7f]");

    private final ApiClient api;
    private final Job job;
    private final List<Line> waiting = new ArrayList<>();
    private int seq;

    LogShipper(ApiClient api, Job job) {
        this.api = api;
        this.job = job;
    }

    @Override
    public void add(String stage, String line) {
        String text = clean(line);
        synchronized (waiting) {
            waiting.add(new Line(seq++, stage, text));
        }
    }

    static String clean(String line) {
        String text = UNWANTED.matcher(line).replaceAll("");
        if (text.length() <= MAX_LENGTH) {
            return text;
        }
        // Never cut an emoji in half: half of one can't be sent.
        int end = Character.isHighSurrogate(text.charAt(MAX_LENGTH - 1)) ? MAX_LENGTH - 1 : MAX_LENGTH;
        return text.substring(0, end);
    }

    /** Called by the timer and once more at the end, so only one thread may send at a time. */
    synchronized void flush() {
        while (true) {
            List<Line> batch;
            synchronized (waiting) {
                batch = List.copyOf(waiting.subList(0, Math.min(waiting.size(), MAX_BATCH)));
            }
            if (batch.isEmpty()) {
                return;
            }
            try {
                api.sendLogs(job, batch);
            } catch (HttpClientErrorException e) {
                // The API refused these lines, so sending them again won't help.
                log.warn("Dropped {} log lines of run {}: {}", batch.size(), job.id(), e.getMessage());
            } catch (RestClientException e) {
                log.warn("Couldn't send logs of run {}, trying again: {}", job.id(), e.getMessage());
                return;
            }
            synchronized (waiting) {
                waiting.subList(0, batch.size()).clear();
            }
        }
    }
}
