-- What Gemini read in a README. One row per version of a repo, so each is paid for once.
CREATE TABLE plans (
    repo_url   text        NOT NULL,
    commit_sha text        NOT NULL,
    summary    text        NOT NULL,
    -- One command per line. Both are null when the suggested commands broke our rules.
    install    text,
    run        text,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (repo_url, commit_sha)
);

CREATE TABLE findings (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    run_id      uuid   NOT NULL REFERENCES runs (id) ON DELETE CASCADE,
    tool        text   NOT NULL,
    severity    text   NOT NULL CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    description text   NOT NULL
);

CREATE INDEX findings_by_run ON findings (run_id);
