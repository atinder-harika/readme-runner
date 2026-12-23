package dev.atinder.readmerunner.service;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Counts what each visitor does per day. */
@Service
@Profile("!worker")
public class VisitorLimit {

    // shortcut: kept in memory, so a restart resets it and a second API server would count separately.
    private final Map<String, Integer> used = new HashMap<>();
    private LocalDate day = LocalDate.now(ZoneOffset.UTC);

    /** Uses one of the visitor's turns. Returns false when none are left today. */
    public synchronized boolean tryUse(String action, String visitor, int perDay) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        if (!today.equals(day)) {
            used.clear();
            day = today;
        }
        String key = action + " " + visitor;
        if (used.getOrDefault(key, 0) >= perDay) {
            return false;
        }
        used.merge(key, 1, Integer::sum);
        return true;
    }

    public void use(String action, String visitor, int perDay) {
        if (!tryUse(action, visitor, perDay)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "That's " + perDay + " runs today, which is the limit. Come back tomorrow.");
        }
    }
}
