package dev.atinder.readmerunner.service;

import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.atinder.readmerunner.entity.RunStatus;
import dev.atinder.readmerunner.repository.FindingRepository;
import dev.atinder.readmerunner.repository.FindingRepository.Finding;
import dev.atinder.readmerunner.repository.RunRepository;

/** Stores a run's result and findings together, or neither. */
@Service
@Profile("!worker")
public class RunFinisher {

    private final RunRepository runs;
    private final FindingRepository findings;

    public RunFinisher(RunRepository runs, FindingRepository findings) {
        this.runs = runs;
        this.findings = findings;
    }

    /** Returns false when this worker no longer owns the run. failureReason is null when it worked. */
    @Transactional
    public boolean finish(UUID id, String workerId, int attempt, String failureReason, List<Finding> found) {
        RunStatus status = failureReason == null ? RunStatus.SUCCEEDED : RunStatus.FAILED;
        if (runs.finish(id, workerId, attempt, status.name(), failureReason) == 0) {
            return false;
        }
        findings.add(id, found);
        return true;
    }
}
