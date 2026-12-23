# README Runner

Paste a public GitHub repo and watch it download, install and run in a sandbox, live. At the end you get a plain answer: it runs, or the step that failed and why.

[![CI](https://github.com/atinder-harika/readme-runner/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/atinder-harika/readme-runner/actions/workflows/ci.yml)

[![Watch the demo video: README Runner](docs/demo.jpg)](https://youtu.be/CmgtXge6deo)

**[Watch the 2 minute demo](https://youtu.be/CmgtXge6deo)**

> **Status:** works locally, in CI and on AWS. The live site is only up for demos, because servers cost money even when nobody visits.

## Why

Setup instructions are written for people who already know the tools, and many are out of date. People who don't code get stuck at step one.

## How it works

```mermaid
flowchart LR
    U[Browser] -->|repo link| S[Site and API]
    S -->|live logs| U
    S <--> DB[(PostgreSQL)]
    S <-->|run events| K[Kafka]
    S -->|README in, steps out| G[Gemini]
    W[Worker] -->|asks for runs, sends logs| S
    W --> B[gVisor sandbox]
    B -->|approved sites only| N[GitHub and packages]
```

1. You sign in with GitHub and start a run. The site puts it in a queue in PostgreSQL.
2. A worker takes the run. If the worker crashes, another try starts by itself, up to 3 in total.
3. The repo is downloaded, scanned, installed and started. Each stage gets a new gVisor container with limits on memory, processes, disk and time.
4. Gemini suggests commands from the README. Only known, simple commands are accepted. If they fail, the usual steps for the language are tried.
5. Every log line goes to your browser as it happens. Every status change goes through Kafka into a history.

## Engineering decisions

- **PostgreSQL is the queue, not Kafka.** A run takes minutes and needs its own time limit. If a worker dies, its run goes back in the queue. In a test, 10 workers were killed mid-run and all 40 runs still finished exactly once.
- **gVisor around strangers' code.** Plain Docker shares the machine's kernel. The sandbox also has no internet while the repo runs, and 9 attack tests check that it holds.
- **Kafka only carries the history.** The status and its event are saved in one transaction, so a crash can't lose an event.

The reasons and trade-offs behind each part are in [NOTES.md](NOTES.md).

## Built with

Java 25, Spring Boot 4, PostgreSQL, Kafka, Docker with gVisor, Kubernetes, Terraform for AWS, GitHub Actions, JUnit and Testcontainers.

## Run it locally

You need Java 25, Maven and Docker.

1. Copy `.env.example` to `.env` and set `WORKER_TOKEN` to any long random text.
2. Start the database, Kafka and the sandbox host: `docker compose up -d --build --wait`
3. Start the site: `mvn spring-boot:run`
4. In a second terminal, start the worker: `mvn spring-boot:run -Dspring-boot.run.profiles=worker`
5. Open http://localhost:8080

The worker downloads its container images the first time it starts, so give it a few minutes. Without the GitHub login settings in `.env`, runs need no login.

### In Kubernetes

You also need [kind](https://kind.sigs.k8s.io) and kubectl. This uses the same `.env`:

1. Start a local cluster with everything in it: `sh infra/kubernetes/up.sh`
2. Open the site: `kubectl --context kind-readme-runner -n readme-runner port-forward service/site 8090:8080`, then http://localhost:8090
3. Delete it again: `kind delete cluster --name readme-runner`

### On AWS

One command puts it live and one takes it down. See [infra/terraform](infra/terraform/README.md).

## Limits

- Public GitHub repos up to 500 MB, in Node, Python or Java, with at most 3 parts such as a backend and a frontend
- 10 minutes for a run, and 20 runs a day for each visitor
- PostgreSQL is the only database a repo can get
- The sandbox is offline while the repo runs, so apps that need the internet or an API key can't fully work

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Work starts from an assigned issue, and every PR needs a demo video.

## Credits

Built by Atinder Harika. Much of the code was written with Claude and reviewed by Atinder. Licensed under [MIT](LICENSE).
