package dev.atinder.readmerunner.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "runs")
public class Run {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    private String repoUrl;
    private String commitSha;

    // STRING stores the name. The default stores a number, which breaks if the order changes.
    @Enumerated(EnumType.STRING)
    private RunStatus status = RunStatus.QUEUED;

    private String failureReason;
    private int attempt;
    private String workerId;
    private Instant leaseUntil;
    private Instant createdAt = Instant.now();
    private Instant startedAt;
    private Instant finishedAt;

    protected Run() {
        // JPA needs a no-argument constructor to build objects from rows.
    }

    public Run(String repoUrl) {
        this.repoUrl = repoUrl;
    }

    public UUID getId() {
        return id;
    }

    public String getRepoUrl() {
        return repoUrl;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public int getAttempt() {
        return attempt;
    }

    public RunStatus getStatus() {
        return status;
    }
}
