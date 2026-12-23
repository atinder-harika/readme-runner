# Why things are the way they are

One entry per feature: why it exists, how it works, and what it costs.

## Job queue in PostgreSQL
- **Why:** runs must survive a crashed worker, and two workers must never take the same run.
- **How:** `FOR UPDATE SKIP LOCKED` hands out runs. A worker holds a 30 second lease and renews it every 10. The reaper puts expired runs back, up to 3 attempts. Every write checks the worker and attempt.
- **Trade-off:** workers ask every 2 seconds, so a run can wait that long. A message broker would push, but has no per-job lease.

## Sandbox
- **Why:** we run strangers' code.
- **How:** clone, scan, install and run each get a new gVisor container with fixed limits. Clone, the dependency scan and install have network, only through a proxy with a list of approved sites. The secret scan and run have none.
- **Limits:** 1 CPU and 1 GB of memory for each part, 512 processes, 5 GB of disk, and 10 minutes for the whole run. No root user, no Linux capabilities, and only the project folder is writable.
- **Trade-off:** gVisor is slower than plain Docker, and apps that need the internet can't fully run.

## GitHub login
- **Why:** each run costs us computing power, and an address can be shared or changed. A GitHub account is harder to fake.
- **How:** Spring Security sends the visitor to GitHub and back to the same repo page. We ask for no permissions, so we only see the public profile. Only starting a run needs the login. The daily limit counts by GitHub account. Nothing about the visitor is saved in the database.
- **Safety:** starting a run also needs a token that only our own page can read, so another website can't start runs in a visitor's name.
- **Trade-off:** logins are kept in memory, so a restart signs everyone out, and a second site server would need a shared store. Without the login settings the login is off, which is easy for local use. On AWS the site refuses to start without them.

## Live logs
- **Why:** watching it happen is the product.
- **How:** the worker sends lines in batches twice a second. They are stored in PostgreSQL and sent to browsers as server-sent events. `seq` makes a resent batch harmless, and `Last-Event-ID` lets a browser continue after a lost connection.
- **Trade-off:** each viewer reads the database twice a second, capped at 200 viewers. `LISTEN/NOTIFY` is the next step.
- **Safety:** logs are strangers' text. The worker removes every terminal code except colours, the page adds lines as text and never as HTML, and the content security policy blocks foreign scripts.

## README plan from Gemini
- **Why:** the README is what we're testing, and every one is written differently.
- **How:** Gemini returns a summary and commands as JSON. A command is accepted only if it starts with a known program and has no characters that could chain a second command. Plans are saved per commit, so each version is paid for once.
- **Trade-off:** a README could try to trick the model. The worst case is a wrong command inside the sandbox. If the plan fails, the usual steps are tried.

## Scanning
- **Why:** people should know about old, risky dependencies and leaked keys.
- **How:** OSV-Scanner and gitleaks run inside the same sandbox. Leaked keys are never shown, only where they are.
- **Trade-off:** findings don't stop a run, and a clean scan is not proof that code is safe.

## Repos with a backend and a frontend
- **Why:** full-stack repos keep each half in its own folder, so looking only at the top found nothing to run.
- **How:** each part gets its own container, 1 GB of memory and prefix in the log. A part that answers stays up until all have answered, so they really run together. If one fails, the others stop and the failed one is named. A repo that mentions PostgreSQL gets an empty one on a private network with no way out.
- **Trade-off:** it proves each part starts, not that the frontend can talk to the backend. That needs the repo's own settings. Only PostgreSQL is supported, and one run can now use up to 3.5 GB.

## Java 21 for older projects
- **Why:** many projects made for Java 21 or older don't build on 25. Service Status failed that way, because Lombok's code generation is off by default there.
- **How:** a build file that asks for 22 or newer gets Java 25. Everything else gets 21.
- **Trade-off:** a version set in an unusual way is missed and gets 21.

## One label per worker
- **Why:** a starting worker deletes what a crashed one left behind. A second worker on the same Docker host deleted the first one's sandboxes too.
- **How:** everything a worker creates carries its `SANDBOX_LABEL`, and it only cleans up its own.
- **Trade-off:** each extra worker on a host must be given its own label.

## Run events in Kafka
- **Why:** `runs` only knows a run's latest status. The history keeps every step, such as an attempt whose worker died. Other programs can read the same events without touching our tables.
- **How:** a database trigger writes each status change to `outbox` in the same transaction. Every second one server sends the outbox to the topic `run-events` and deletes what Kafka confirmed. A listener stores the events in `run_history` and skips ids it already has. The run id is the message key, so a run's events stay in order.
- **When things break:** if Kafka is down, runs carry on and events wait in the outbox. If the history can't be stored, the listener retries until it can. A message that can't be read moves to `run-events-unreadable`.
- **Trade-off:** for one reader, writing the history straight from the trigger would be simpler. Kafka pays off with a second reader. It has one server and one copy of each message, and the trigger is easy to miss when reading only the Java code.

## Kubernetes
- **Why:** it restarts what crashes, and one command adds a worker. `infra/kubernetes/up.sh` starts everything in a local cluster (kind), and CI does the same and runs a real repo.
- **How:** the site and the worker are Deployments, PostgreSQL and Kafka are StatefulSets because they need their disk back. Each worker pod has its own sandbox host as a sidecar. A network policy lets only the site reach the database and Kafka.
- **Liveness and readiness:** if liveness fails, Kubernetes restarts the site. If readiness fails, it only stops sending visitors. A stopped database should not restart the site, so neither checks it.
- **Trade-off:** the sandbox host is a privileged container, so a break-out of gVisor would reach the whole machine. In production, workers belong on their own machines. A new worker downloads its images again, which takes minutes. The network policy does nothing on Docker Desktop, whose Linux kernel lacks a needed part, so only CI proves it. The worker never has the database password either way.
- **Found on the way:** the sandbox's proxy was killed again and again. Kubernetes allows a billion open files and squid reserves memory for each, about 5 GB. The sandbox host now sets its own limit.

## AWS with Terraform
- **Why:** the whole setup is readable, repeatable and gone with one command.
- **How:** free parts always exist. Servers, public IPs and the database only exist with `run_servers=true`. A test plans against a pretend AWS in CI and fails if anything paid is created by default.
- **Safety:** the worker has its own role that can read one key, its own token. AWS's ready-made policy for remote access would have let it read every key, so the permissions are written out instead. No SSH port is open, and nobody can connect to the worker.
- **Keys:** Terraform only creates placeholders. The real values are set by hand and never reach the code or the state file.
- **Why it isn't always on:** AWS rents servers by the hour, busy or idle, about $113 a month here. `live.ps1 up` and `live.ps1 down` create and delete them, so a demo costs cents.
- **Why not a server per run:** Lambda and Fargate don't allow the privileged container that the sandbox host needs. Starting an EC2 server for each run would work, but visitors would wait minutes, and the site and the database would still cost about $34 a month.
- **Trade-off:** servers have public IPs instead of a NAT gateway, which would cost about $33 a month more. The state is a local file, so only one person can apply.

## Choices we made early
| Choice | Why | Not chosen |
|---|---|---|
| PostgreSQL as the queue | One system, with a lease for each run | Kafka: no lease per message, and a slow run would block the ones behind it |
| Docker with gVisor | Strangers' code needs more than plain Docker | Firecracker: needs access to the processor's virtualization |
| Server-sent events | Logs only flow one way, and browsers reconnect by themselves | WebSockets: useful once visitors can type into a sandbox |
| One codebase, two programs | The site and the worker share code but not rights | Two repos |
| The worker calls the API | A hacked worker has no database login | Direct database access: less code |
| Thymeleaf and plain JavaScript | One page, and text is escaped by default | A JavaScript framework |
