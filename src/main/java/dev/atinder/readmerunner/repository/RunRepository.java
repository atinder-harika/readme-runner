package dev.atinder.readmerunner.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import dev.atinder.readmerunner.entity.Run;

// Every time comes from the database clock (now()), so workers with wrong clocks can't break a lease.
public interface RunRepository extends JpaRepository<Run, UUID> {

    @Transactional
    @Query(nativeQuery = true, value = """
            UPDATE runs
            SET status = 'RUNNING',
                worker_id = :workerId,
                attempt = attempt + 1,
                lease_until = now() + interval '30 seconds',
                started_at = now()
            WHERE id = (
                SELECT id FROM runs
                WHERE status = 'QUEUED'
                ORDER BY created_at
                LIMIT 1
                FOR UPDATE SKIP LOCKED
            )
            RETURNING *
            """)
    Optional<Run> claim(String workerId);

    /** Returns 0 when this worker no longer owns the run. */
    @Transactional
    @Modifying
    @Query(nativeQuery = true, value = """
            UPDATE runs
            SET lease_until = now() + interval '30 seconds'
            WHERE id = :id AND status = 'RUNNING' AND worker_id = :workerId AND attempt = :attempt
            """)
    int heartbeat(UUID id, String workerId, int attempt);

    /** Returns 0 when this worker no longer owns the run. */
    @Transactional
    @Modifying
    @Query(nativeQuery = true, value = """
            UPDATE runs
            SET status = :status, failure_reason = :failureReason, finished_at = now()
            WHERE id = :id AND status = 'RUNNING' AND worker_id = :workerId AND attempt = :attempt
            """)
    int finish(UUID id, String workerId, int attempt, String status, String failureReason);

    @Transactional
    @Modifying
    @Query(nativeQuery = true, value = """
            UPDATE runs
            SET status = 'QUEUED', worker_id = NULL, lease_until = NULL
            WHERE status = 'RUNNING' AND lease_until < now() AND attempt < 3
            """)
    int requeueExpired();

    @Transactional
    @Modifying
    @Query(nativeQuery = true, value = """
            UPDATE runs
            SET status = 'FAILED', failure_reason = 'Worker lost after 3 attempts', finished_at = now()
            WHERE status = 'RUNNING' AND lease_until < now() AND attempt >= 3
            """)
    int failExpired();
}
