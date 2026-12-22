CREATE TABLE runs (
    id             uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    repo_url       text        NOT NULL,
    commit_sha     text,
    status         text        NOT NULL DEFAULT 'QUEUED'
        CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED')),
    failure_reason text,
    attempt        int         NOT NULL DEFAULT 0,
    worker_id      text,
    lease_until    timestamptz,
    created_at     timestamptz NOT NULL DEFAULT now(),
    started_at     timestamptz,
    finished_at    timestamptz
);
