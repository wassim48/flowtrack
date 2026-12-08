# FlowTrack

[![Backend CI](https://github.com/wassim48/flowtrack/actions/workflows/backend.yml/badge.svg?branch=main)](https://github.com/wassim48/flowtrack/actions/workflows/backend.yml)
[![Frontend and browser CI](https://github.com/wassim48/flowtrack/actions/workflows/frontend.yml/badge.svg?branch=main)](https://github.com/wassim48/flowtrack/actions/workflows/frontend.yml)
[![Monitoring CI](https://github.com/wassim48/flowtrack/actions/workflows/monitoring.yml/badge.svg?branch=main)](https://github.com/wassim48/flowtrack/actions/workflows/monitoring.yml)

A Jira-inspired project and issue tracker built with Java 21, Spring Boot, React and TypeScript. This personal engineering project explores authorization, transactional consistency, asynchronous events, caching and automated testing.

**Status:** the local Docker demo is ready. Shared deployment is planned.

## Implemented features

- Multiple projects with project-scoped membership and administrator, member and viewer roles.
- Keycloak authentication with Authorization Code + PKCE in the frontend and JWT validation in the API.
- Kanban tickets with description, type, priority, assignee, labels, due date and story points.
- Status transitions, drag and drop, filters and optimistic locking to reject stale updates.
- Sprint planning, a single active sprint per project, explicit handling of unfinished tickets and preserved closing results.
- Comments, ticket activity history and an automatically refreshed inbox for assignments, mentions and ticket milestones.
- Authenticated project SSE streams that refresh open boards, including membership changes and access revocation.
- Administrator membership management with protection against removing the last administrator.

## Demo preview

![FlowTrack Kanban board with a sample ticket in each workflow column](docs/images/kanban.png)

[View the notification inbox](docs/images/notifications.png) or follow the [Alice and Bob walkthrough](docs/demo.md).

## Engineering

| Area | Implementation |
| --- | --- |
| Backend | Java 21, Spring Boot 4.2, Spring MVC, JPA and JDBC, Maven Wrapper |
| Frontend | React 19, TypeScript, Vite, Keycloak JS |
| Security | Spring Security OAuth2 Resource Server, JWT, project-level authorization |
| Persistence | PostgreSQL 16, Flyway migrations, database constraints |
| Cache | Redis 7 board cache with transactional revision invalidation and database fallback |
| Events | Kafka 4.3, transactional outbox, retry handling and idempotent consumers |
| Tests | JUnit, Spring Boot Test, Testcontainers, Vitest, Playwright |
| CI | GitHub Actions for backend tests, frontend build and tests, the packaged browser scenario, and monitoring rules |
| Local delivery | Docker Compose, packaged Spring Boot API, nginx gateway for React, API and Keycloak |
| Observability | Actuator, Micrometer, Prometheus, Grafana, Alertmanager and Mailpit |

The backend is a modular monolith organized by business capability. PostgreSQL stores application state and the outbox in the same transaction. Kafka consumers build notifications and activity history, while SSE informs open project sessions that data has changed. Redis accelerates board reads without replacing database authorization checks.

Database constraints and application checks enforce project isolation, issue numbering, membership rules and sprint invariants. Write paths coordinate through project locking, and ticket updates also check their version.

## Architecture

```mermaid
flowchart LR
    UI["React browser"] -->|REST and SSE| Gateway["nginx gateway"]
    Gateway --> API["Spring Boot API"]
    Gateway --> IdP["Keycloak"]
    API -->|Fetch JWT signing keys| IdP
    API -->|Project access, writes and outbox| DB[("PostgreSQL")]
    API -->|Versioned board cache| Cache[("Redis")]
    API -->|Outbox publisher| Kafka["Kafka"]
    Kafka -->|Activity, notifications and board updates| API
    API -->|Assignment emails| Mailpit["Mailpit"]
    Prometheus["Prometheus"] -->|Scrape metrics| API
    Grafana["Grafana"] -->|Query metrics| Prometheus
```

A ticket status change commits the updated ticket and an outbox event in one PostgreSQL transaction. The publisher retries delivery to Kafka. Consumers deduplicate activity and notifications, and the API sends an SSE signal so open browsers reload the board. Board reads check project membership in PostgreSQL, then try Redis using the current board revision. If Redis is unavailable, PostgreSQL serves the board.

## Run the Docker demo

From the repository root with Docker Compose 2.24.4 or newer:

```sh
docker compose -f infrastructure/docker-compose.yml -f infrastructure/compose.app.yml up --build --wait
```

Open [FlowTrack on localhost:8088](http://localhost:8088). Sign in as `alice`, `bob` or `carol` using the demo password `flowtrack-demo`. The demo has its own Docker volumes. See the [demo guide](docs/demo.md) for the collaboration walkthrough and the packaged browser test.

## Run locally for development

Prerequisites: Java 21, Node 22 and Docker with Docker Compose. Use separate terminals for infrastructure, API and frontend.

```sh
cd infrastructure
docker compose up -d --build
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
| Swagger UI (opt-in) | http://localhost:8080/swagger-ui.html |
| Keycloak | http://localhost:8081 |
| PostgreSQL | localhost:15432 |
| Redis | localhost:16379 |
| Kafka | localhost:19092 |

Compose configuration and the imported Keycloak realm are intended for local development. Configure secrets, origins, TLS and identity-provider settings before a shared deployment.

Monitoring and security configuration are described in the [security guide](docs/security.md).

## Local monitoring

The optional monitoring stack tracks API availability and latency, Redis cache outcomes, connected SSE clients and Kafka outbox delivery. Prometheus evaluates the alert rules and Alertmanager sends firing and resolved alerts to the local Mailpit inbox. See the [monitoring guide](docs/monitoring.md) to start the stack and inspect alerts.

## Validation

```powershell
# From backend/flowtrack-api, with Docker running
.\mvnw.cmd clean verify
```

```sh
# From frontend, with Node 22 and Docker running
npm ci
npm run build
npm test
npx --no-install playwright install chromium
npm run test:e2e:packaged
```

The browser scenario runs the packaged stack in an isolated Docker Compose project with fresh volumes. It covers login, assignment, live Kanban updates, sprints and access revocation across Alice, Bob and Carol. See the [validation guide](docs/quality.md) for Edge support, reports and CI behavior.

## Design notes

- [Redis board cache](docs/kanban-redis.md)
- [Event catalog](docs/event-catalog.md)
- [Sprint lifecycle](docs/sprints.md)
- [Local Prometheus and Grafana dashboard](docs/monitoring.md)
- [Local OpenTelemetry tracing with Jaeger](docs/tracing.md)
- [Membership and access revocation](docs/membership.md)
- [PostgreSQL backup and restore drill](docs/recovery.md)
- [Assignment emails in the local demo](docs/assignment-email.md)

## After the local demo release

- Improve accessibility, responsive layouts and the overall interaction design.
- Define shared-environment recovery procedures and add a deployment pipeline.
- Measure performance under load and use the results to guide database and cache tuning.
- Strengthen production configuration and expand tests for uncovered failure paths.

Wassim Lahdoudi — Java / Spring Boot / React
