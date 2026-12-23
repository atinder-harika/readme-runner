# README Runner

Paste a public GitHub repo, and README Runner tries to get it running in a safe sandbox, then tells you exactly what worked and what didn't.

> **Status: works locally, not hosted yet.** The reasons behind each part are in [NOTES.md](NOTES.md).

Demo: coming with the first working version.

## Why

Most README setup instructions are written for people who already know the tools, and many quietly go out of date. Non-technical people get stuck at step one, and maintainers rarely find out their setup steps are broken.

## How it will work

```mermaid
flowchart LR
    U[User] -->|repo URL| API[Spring Boot API]
    API --> DB[(PostgreSQL)]
    W[Worker] -->|claims jobs| API
    W --> S[Sandboxed container]
    W -->|asks for a setup plan| LLM[LLM provider]
    W -->|streams logs| API
    API -->|live logs and result| U
```

1. The API checks the repo URL and queues a run in PostgreSQL.
2. A worker on a separate machine claims the run and clones the repo into a throwaway sandbox.
3. An LLM reads the README and proposes setup steps as structured data.
4. The steps run inside the sandbox with strict CPU, memory, time and network limits.
5. Logs stream back live, and the run ends with a clear result: it worked, or the exact step that failed and why.

The AI only suggests steps. The hard part is the backend: running untrusted code safely, and keeping jobs reliable when things go wrong.

## Tech stack (planned)

- **Backend:** Java, Spring Boot, PostgreSQL, Flyway
- **Sandbox:** Docker with gVisor
- **Cloud:** AWS, managed with Terraform
- **Testing:** JUnit, Testcontainers
- **CI:** GitHub Actions

The reasons behind each choice are in the [build plan](docs/BUILD_PLAN.md#stack-decisions).

## Run it locally

You need Java 25, Maven and Docker.

1. Copy `.env.example` to `.env` and set `WORKER_TOKEN` to any long random text.
2. Start the database, Kafka and the sandbox host: `docker compose up -d --build --wait`
3. Start the site: `mvn spring-boot:run`
4. In a second terminal, start the worker: `mvn spring-boot:run -Dspring-boot.run.profiles=worker`
5. Open http://localhost:8080

The worker downloads its container images the first time it starts, so give it a few minutes.

### In Kubernetes

You also need [kind](https://kind.sigs.k8s.io) and kubectl. This uses the same `.env`:

1. Start a local cluster with everything in it: `sh infra/kubernetes/up.sh`
2. Open the site: `kubectl --context kind-readme-runner -n readme-runner port-forward service/site 8090:8080`, then http://localhost:8090
3. Delete it again: `kind delete cluster --name readme-runner`

## Limitations

Planned for the first version:

- Public GitHub repos only
- Node, Python and Java projects, with at most 3 parts such as a backend and a frontend
- No desktop apps, GPU workloads or projects that need paid API keys
- Won't be open to the public until the sandbox has been tested

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Work starts from an assigned issue, and every PR needs a demo video.
