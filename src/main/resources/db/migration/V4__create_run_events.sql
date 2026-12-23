-- Events that still have to reach Kafka. Written in the same transaction as the run, so neither exists without the other.
CREATE TABLE outbox (
    id             bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    run_id         uuid        NOT NULL,
    repo_url       text        NOT NULL,
    commit_sha     text,
    status         text        NOT NULL,
    attempt        int         NOT NULL,
    failure_reason text,
    happened_at    timestamptz NOT NULL DEFAULT now()
);

-- Every status a run has had. runs only knows the latest one. No link to runs, so history outlives a deleted run.
CREATE TABLE run_history (
    -- The outbox id. An event that arrives twice is stored once.
    event_id       bigint      PRIMARY KEY,
    run_id         uuid        NOT NULL,
    repo_url       text        NOT NULL,
    commit_sha     text,
    status         text        NOT NULL,
    attempt        int         NOT NULL,
    failure_reason text,
    happened_at    timestamptz NOT NULL
);

CREATE INDEX run_history_by_run ON run_history (run_id, event_id);

-- A trigger, so no code that changes a run can forget the event.
CREATE FUNCTION add_run_event() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO outbox (run_id, repo_url, commit_sha, status, attempt, failure_reason)
    VALUES (NEW.id, NEW.repo_url, NEW.commit_sha, NEW.status, NEW.attempt, NEW.failure_reason);
    RETURN NULL;
END
$$;

CREATE TRIGGER run_created AFTER INSERT ON runs
    FOR EACH ROW EXECUTE FUNCTION add_run_event();

CREATE TRIGGER run_changed AFTER UPDATE OF status ON runs
    FOR EACH ROW WHEN (OLD.status <> NEW.status) EXECUTE FUNCTION add_run_event();
