# Why things are the way they are

One entry per feature: why it exists, how it works, and what it costs.

## Job queue in PostgreSQL
- **Why:** runs must survive a crashed worker, and two workers must never take the same run.
- **How:** `FOR UPDATE SKIP LOCKED` hands out runs. A worker holds a 30 second lease and renews it every 10. The reaper puts expired runs back, up to 3 attempts. Every write checks the worker and attempt.
- **Trade-off:** workers ask every 2 seconds, so a run can wait that long. A message broker would push, but has no per-job lease.

## Sandbox
- **Why:** we run strangers' code.
- **How:** clone, scan, install and run each get a new gVisor container with fixed limits. Clone, the dependency scan and install have network, only through a proxy with a list of approved sites. The secret scan and run have none.
- **Trade-off:** gVisor is slower than plain Docker, and apps that need the internet can't fully run.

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
