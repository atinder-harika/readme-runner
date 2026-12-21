# Scope: first version

Drafted by Claude from Atinder's user story, who asked for the choices to be made. Limits are starting values, not measurements.

## Goal
A non-technical person pastes a public GitHub URL into a web page and learns whether the repo looks safe, whether it runs, and how to set it up.

## Journey
1. Paste the URL.
2. The URL and repo size are checked and a run is queued.
3. A worker claims the run and clones the repo into a sandbox.
4. The code is scanned. A serious finding ends the run.
5. AI reads the README and proposes steps. The steps are validated.
6. Steps run under limits while logs stream to the page.
7. A check decides the result: tests pass or the app answers on its port.
8. The user sees a plain verdict and the setup steps that worked.

## Stack
| Choice | Why | Not chosen |
|---|---|---|
| Java 25, Spring Boot 4 | Newest long-term Java release | Java 21: more widely deployed today |
| Hosted on AWS (EC2 + RDS, us-east-2) | Testable from a browser, real cloud operations | Local install: needs Docker and gVisor on the user's PC |
| One web page | No install for a non-technical user | CLI, frontend framework |
| PostgreSQL as the queue | One system, `SKIP LOCKED` is enough | Kafka for jobs (Kafka is for run events, Tuesday) |
| Docker with gVisor | Hostile code needs more than plain Docker | Firecracker: needs KVM |
| Server-sent events | Logs flow one way | WebSockets |
| One Spring Boot app, worker behind a profile | One build, still deployable apart | Two projects |
| Worker talks to PostgreSQL with a limited role | Less code | Internal API with a token: safer if the worker host is compromised |

## Tables
| Table | Columns |
|---|---|
| `runs` | `id`, `repo_url`, `status`, `failure_reason`, `attempt`, `worker_id`, `lease_until`, `created_at`, `started_at`, `finished_at` |
| `run_steps` | `id`, `run_id`, `position`, `command`, `status`, `exit_code`, `started_at`, `finished_at` |
| `run_logs` | `id`, `run_id`, `content`, `created_at` |
| `findings` | `id`, `run_id`, `tool`, `severity`, `description` |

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
| `GET /runs/{id}/logs` | Log stream (SSE). `404` if unknown |

## Sandbox limits
1 CPU, 1 GB memory, 512 processes, 10 minutes, 5 GB disk. Non-root, read-only root, all capabilities dropped. Network only during clone and install, through an allowlist (GitHub and package registries). None while the project runs. No access to the instance metadata service.

## Scanning and AI
- OSV-Scanner for vulnerable dependencies, gitleaks for committed secrets. A scan is not a guarantee of safety.
- Gemini Flash-Lite, model name in configuration. At most 10 steps, allowlisted commands only.

## Tests
- Two workers never claim the same run.
- A killed worker's run is re-queued, and fails after 3 attempts.
- A stale worker cannot write a result.
- Fork bomb, memory bomb, outbound request, write outside the workspace and privilege escalation are all blocked.

## Cut from the first version
Local installer and CLI, using the running app from the browser, API key prompts, private repos, multi-service projects, cancel, AI repair loop.

## If behind
Drop in this order: the AI step (run the README's shell blocks), public access (record a demo), scanning. Tests and sandbox limits stay. Without GitHub login and rate limits, the service is not public.
