CREATE TABLE run_logs (
    id         bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    run_id     uuid        NOT NULL REFERENCES runs (id) ON DELETE CASCADE,
    attempt    int         NOT NULL,
    seq        int         NOT NULL,
    stage      text        NOT NULL,
    content    text        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    -- A worker that resends a batch after a timeout can't create duplicates.
    UNIQUE (run_id, attempt, seq)
);

CREATE INDEX run_logs_by_run ON run_logs (run_id, id);
