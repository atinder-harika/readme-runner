# Scope: first version

Drafted by Claude from Atinder's user story, who asked for the choices to be made. Limits are starting values, not measurements.

## Goal
A non-technical person pastes a public GitHub URL into a web page and learns whether the repo looks safe, whether it runs, and how to set it up.

## Journey
1. Paste the URL.
2. The URL and repo size are checked and a run is queued.
3. A worker claims the run and clones the repo into a sandbox.
4. The code is scanned. Findings are shown and never end the run, because most repos have some and the sandbox contains the code either way.
5. AI reads the README and proposes steps. The steps are validated.
6. Steps run under limits while logs stream to the page.
7. A check decides the result: tests pass or the app answers on its port.
8. The user sees a plain verdict and the setup steps that worked.

## The page
Looks like a terminal window: a banner with the logo when logs start, then colored log lines. Colors come from the terminal color codes, applied only after all text is escaped.

## Stack
| Choice | Why | Not chosen |
|---|---|---|
| Java 25, Spring Boot 4 | Newest long-term Java release | Java 21: more widely deployed today |
| Hosted on AWS (EC2 + RDS, us-east-2) | Testable from a browser, real cloud operations | Local install: needs Docker and gVisor on the user's PC |
| One web page | No install for a non-technical user | CLI, frontend framework |
| PostgreSQL as the queue | One system, `SKIP LOCKED`, leases and a retry count are simple here | Kafka for jobs: no per-job lease, and a slow job blocks its partition. Kafka carries run events on Tuesday |
| Docker with gVisor | Hostile code needs more than plain Docker | Firecracker: needs KVM |
| Server-sent events | Logs flow one way, and the browser reconnects by itself | WebSockets: later, when users can type into a sandbox |
| One Spring Boot codebase, API and worker as two profiles | One build, two deployables | Two repos |
| JPA entities, Thymeleaf for the one page | Entities are the Spring standard, and Thymeleaf escapes text by default | Plain SQL (JDBC); a JavaScript framework |
| Worker talks to the API with a token | A compromised worker host gets no database login | Direct database access: less code |
| `githubcheck.atinder.dev/owner/repo` | Swap the host in a GitHub URL; no `//` in the path | A full URL pasted after the site address |

## Tables
| Table | Columns |
|---|---|
| `runs` | `id`, `repo_url`, `commit_sha`, `status`, `failure_reason`, `attempt`, `worker_id`, `lease_until`, `created_at`, `started_at`, `finished_at` |
| `run_logs` | `id`, `run_id`, `attempt`, `seq`, `stage`, `content`, `created_at` |
| `plans` | `repo_url`, `commit_sha`, `summary`, `install`, `run`, `created_at` |
| `findings` | `id`, `run_id`, `tool`, `severity`, `description` |

There is no `run_steps` table: the steps are the log lines that start with `$`.

## Statuses
| From | To | When |
|---|---|---|
| `QUEUED` | `RUNNING` | A worker claims it, `attempt` goes up |
| `RUNNING` | `SUCCEEDED` | The check passes |
| `RUNNING` | `FAILED` | A step, scan, check or time limit fails |
| `RUNNING` | `QUEUED` | Lease expired and `attempt` < 3 |
| `RUNNING` | `FAILED` | Lease expired and `attempt` = 3 |

Lease 30 s, heartbeat every 10 s. Every worker write is conditional on `status = 'RUNNING'`, `worker_id` and `attempt`, so a worker that lost its lease changes nothing.

## Endpoints
| Method and path | Result |
|---|---|
| `GET /` | The web page |
| `POST /runs` `{repoUrl}` | `202` with the run id. `400` for a bad URL or oversized repo, `429` over the rate limit |
| `GET /runs/{id}` | Status, steps, findings. `404` if unknown |
| `GET /repos/{owner}/{repo}` | Facts from GitHub. `404` if missing or private |
| `GET /repos/{owner}/{repo}/plan` | Summary and steps from the README. `204` if there is no plan |
| `GET /runs/{id}/logs` | Log stream (SSE). `404` if unknown |
| `GET /{owner}/{repo}` | The page for that repo. Opening it never starts a run; a click does (`POST /runs`). Opening fetches repo stats and asks Gemini for a plan in advance. The plan is cached per repo and commit, and capped per visitor per day. Nothing runs until the click. |
| `POST /internal/jobs/claim` | Worker takes the next job, with `SKIP LOCKED`. `204` if none |
| `POST /internal/runs/{id}/heartbeat` | Extends the lease. `409` if the worker no longer owns the run |
| `POST /internal/runs/{id}/logs` | Worker sends log lines |
| `POST /internal/runs/{id}/complete` | Worker sends the result. `409` if it no longer owns the run |

`/runs/...` and `/internal/...` win over `/{owner}/{repo}`, so GitHub users named `runs` or `internal` can't be checked. Run ids are random, not counting numbers. Internal paths need the worker token. Log text is shown as plain text only, never as HTML.

## Sandbox limits
1 CPU, 1 GB memory, 512 processes, 10 minutes, 5 GB disk. Non-root, read-only root, all capabilities dropped. Network only during clone and install, through an allowlist (GitHub and package registries). None while the project runs. No access to the instance metadata service.

- **Stages:** clone, install and run are separate containers. Only the project folder carries over.
- **Time:** the 10 minutes cover all three stages.
- **Language:** the first match wins: Java (`pom.xml`, `gradlew`), Python (`requirements.txt`, `pyproject.toml`), Node (`package.json`). None of these: the run fails with "We support Node, Python and Java for now".
- **Repos with several parts:** if nothing matches at the top, each folder one level down is checked, up to 3 parts. All of them must answer at the same time. README steps are only used for repos with one part.
- **Database:** if a part mentions PostgreSQL, the run gets its own empty one, reachable only from that run.
- **It works when** the app answers over HTTP, or a program that ends by itself exits with 0.
- **Processes:** gVisor uses about two host processes for each one inside, so 512 allows roughly 250.

## Scanning and AI
- OSV-Scanner for vulnerable dependencies, gitleaks for committed secrets. A scan is not a guarantee of safety.
- Gemini Flash-Lite, model name in configuration. At most 10 steps, allowlisted commands only. If the README's steps fail, the usual steps for the language are tried, and the page says so.
- Limits: 20 runs and 20 plans per visitor per day, 300 plans per day in total.

## Tests
- Two workers never claim the same run.
- A killed worker's run is re-queued, and fails after 3 attempts.
- A stale worker cannot write a result.
- Fork bomb, memory bomb, outbound request, write outside the workspace and privilege escalation are all blocked.

## Cut from the first version
Local installer and CLI, using the running app from the browser, API key prompts, private repos, multi-service projects, cancel, AI repair loop.

## If behind
Nothing is cut right now. If that changes, Atinder picks what goes. Tests and sandbox limits always stay. Without GitHub login and rate limits, the service is not public.
