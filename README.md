# FlowTrack

A Jira-inspired project and issue tracker built with Java 21, Spring Boot, React and TypeScript. This personal engineering project explores authorization, transactional consistency, asynchronous events, caching and automated testing.

**Status:** active development. The application runs locally; production deployment and operational hardening remain in progress.

## Implemented features

- Multiple projects with project-scoped membership and administrator, member and viewer roles.
- Keycloak authentication with Authorization Code + PKCE in the frontend and JWT validation in the API.
- Kanban tickets with description, type, priority, assignee, labels, due date and story points.
- Status transitions, drag and drop, filters and optimistic locking to reject stale updates.
- Sprint planning, a single active sprint per project, explicit handling of unfinished tickets and preserved closing results.
- Comments, mentions, a persistent notification inbox and ticket activity history.
- Authenticated project SSE streams that refresh open boards, including membership changes and access revocation.
- Administrator membership management with protection against removing the last administrator.

## Engineering

| Area | Implementation |
| --- | --- |
| Backend | Java 21, Spring Boot 3.5, Spring MVC, JPA and JDBC, Maven Wrapper |
| Frontend | React 19, TypeScript, Vite, Keycloak JS |
| Security | Spring Security OAuth2 Resource Server, JWT, project-level authorization |
| Persistence | PostgreSQL 16, Flyway migrations, database constraints |
| Cache | Redis 7 board cache with transactional revision invalidation and database fallback |
| Events | Kafka 3.9, transactional outbox, retry handling and idempotent consumers |
| Tests | JUnit, Spring Boot Test, Testcontainers, Vitest, Playwright |
| CI | GitHub Actions backend, frontend and browser validation; coverage and test reports |
| Local operations | Docker Compose, Spring Boot Actuator, OpenAPI |

The backend is a modular monolith organized by business capability. PostgreSQL stores application state and the outbox in the same transaction. Kafka consumers build notifications and activity history, while SSE informs open project sessions that data has changed. Redis accelerates board reads without replacing database authorization checks.

Database constraints and application checks enforce project isolation, issue numbering, membership rules and sprint invariants. Write paths coordinate through project locking, and ticket updates also check their version.

## Run the Docker demo

From the repository root with Docker Compose 2.24.4 or newer:

```sh
docker compose -f infrastructure/docker-compose.yml -f infrastructure/compose.app.yml up --build --wait
```

Open [FlowTrack on localhost:8088](http://localhost:8088) and sign in as `alice` with password `flowtrack-demo`. The demo includes Bob and Carol. See the [demo guide](docs/demo.md) for the collaboration walkthrough and the packaged browser test.

## Run locally for development

Prerequisites: Java 21, Node 22 and Docker with Docker Compose. Use separate terminals for infrastructure, API and frontend.

```sh
cd infrastructure
docker compose up -d
```

From `backend/flowtrack-api`:

```powershell
.\mvnw.cmd spring-boot:run
```

On Linux/macOS use `bash mvnw spring-boot:run`.

From `frontend`:

```sh
npm ci
npm run dev
```

| Service | Local address |
| --- | --- |
| Frontend | http://localhost:5173 |
| API | http://localhost:8080 |
| API health | http://localhost:8080/actuator/health |
| Swagger UI | http://localhost:8080/swagger-ui.html |
| Keycloak | http://localhost:8081 |
| PostgreSQL | localhost:15432 |
| Redis | localhost:16379 |
| Kafka | localhost:19092 |

Compose configuration and the imported Keycloak realm are intended for local development. Configure secrets, origins, TLS and identity-provider settings before a shared deployment.

## Validation

```powershell
# From backend/flowtrack-api, with Docker running
.\mvnw.cmd clean verify
```

```sh
# From frontend
npm run build
npm test
npx --no-install playwright install --with-deps chromium
npm run test:e2e
```

The browser runner creates isolated containers and temporary test identities. It does not use existing local projects. See [the validation guide](docs/quality.md) for prerequisites, Edge support, report locations and CI behavior.

## Design notes

- [Redis board cache](docs/kanban-redis.md)
- [Event catalog](docs/event-catalog.md)
- [Sprint lifecycle](docs/sprints.md)
- [Local Prometheus and Grafana dashboard](docs/monitoring.md)
- [Membership and access revocation](docs/membership.md)

## Remaining work

- Compare implemented behavior with the complete product blueprint and close the remaining functional gaps.
- Improve accessibility, responsive layouts and the overall interaction design.
- Add alerting, backup/restore verification and a deployment pipeline.
- Measure performance under load and use the results to guide database and cache tuning.
- Strengthen production configuration and expand tests for uncovered failure paths.

Wassim Lahdoudi — Java / Spring Boot / React
