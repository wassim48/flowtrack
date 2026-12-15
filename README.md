# FlowTrack

[![Backend CI](https://github.com/wassim48/flowtrack/actions/workflows/backend.yml/badge.svg?branch=main)](https://github.com/wassim48/flowtrack/actions/workflows/backend.yml)
[![Frontend and browser CI](https://github.com/wassim48/flowtrack/actions/workflows/frontend.yml/badge.svg?branch=main)](https://github.com/wassim48/flowtrack/actions/workflows/frontend.yml)
[![Monitoring CI](https://github.com/wassim48/flowtrack/actions/workflows/monitoring.yml/badge.svg?branch=main)](https://github.com/wassim48/flowtrack/actions/workflows/monitoring.yml)

FlowTrack is a full-stack issue tracker for teams that organize work in projects, Kanban boards, and sprints.

[Run it locally](#run-the-docker-demo) · [Explore the architecture](#architecture)

For the prebuilt, prefilled demo, download the [latest release](https://github.com/wassim48/flowtrack/releases/latest) and follow the [installation guide](docs/release.md).

## Live demo

[Watch the full demo (1:28, English captions)](docs/images/flowtrack-live-demo.mp4) · [Read the walkthrough](docs/demo.md#video-walkthrough) · [Inspect the Kafka recovery test](backend/flowtrack-api/src/test/java/com/flowtrack/events/OutboxIntegrationTest.java)

[See a Kafka consumer catch up in Grafana](docs/monitoring.md#kafka-lag-and-recovery)

![Bob moves a ticket to In progress and the open Kanban board updates for Alice](docs/images/flowtrack-live-preview.gif)

## What to review

| Scenario | What the test verifies |
| --- | --- |
| Kafka is temporarily unavailable | The ticket and its outbox events commit while the broker is paused. After Kafka recovers, the original event IDs reach the broker and replay leaves the inbox and activity history free of duplicates. [Outbox integration test](backend/flowtrack-api/src/test/java/com/flowtrack/events/OutboxIntegrationTest.java) |
| A viewer calls the write API directly | The API denies the viewer's write. [Issue API integration tests](backend/flowtrack-api/src/test/java/com/flowtrack/issues/IssueControllerIntegrationTest.java) |
| Alice and Bob edit the same ticket | The API returns HTTP 409 for the stale version. The editor keeps the draft, merges independent changes and asks which value to keep for fields they both changed. [Browser test](frontend/e2e/assignment.e2e.ts) |
| Alice and Bob work from separate browser sessions | Playwright exercises the packaged app, including assignment email delivery to Mailpit, live board updates, sprint planning and access revocation. [Browser test](frontend/e2e/assignment.e2e.ts) |

## Run the Docker demo

From the repository root with Docker running and Docker Compose 2.24.4 or newer, run:

```sh
docker compose -f infrastructure/docker-compose.yml -f infrastructure/compose.app.yml up --build --wait
```

Open [FlowTrack on localhost:8088](http://localhost:8088). Sign in as `alice` or `bob` using the local demo password `flowtrack-demo`. Bob needs to sign in once before Alice can add him to a project. Follow the [two-browser walkthrough](docs/demo.md) for the full scenario and shutdown command.

## Demo preview

![FlowTrack Kanban board with a sample ticket in each workflow column](docs/images/kanban.png)

[View the notification inbox](docs/images/notifications.png).

## Implemented features

- Project-scoped membership with administrator, member and viewer roles, and protection against removing the last administrator.
- Kanban tickets with descriptions, assignees, priorities, labels, due dates, story points, filters and drag and drop.
- Sprint planning with one active sprint per project, explicit handling of unfinished tickets and preserved closing results.
- Project reports with current ticket counts, average time from In progress to Done, and completion ratios from the last ten closed sprints.
- Comments, ticket activity, an in-app inbox and authenticated live board updates, including membership changes and access revocation.
- Open a ticket from its notification and switch directly to the relevant project. The API checks the recipient and current project membership before returning the ticket.

The cycle average uses completed tickets with both transitions recorded in the activity history and shows how many tickets were measured. Sprint ratios use the ticket counts recorded at closure. [Reports integration test](backend/flowtrack-api/src/test/java/com/flowtrack/reports/ProjectReportIntegrationTest.java)

## Engineering

| Area | Implementation |
| --- | --- |
| Backend | Java 21, Spring Boot 4.2, Spring MVC, JPA and JDBC, Maven Wrapper |
| Frontend | React 19, TypeScript, Vite, Keycloak JS |
| Security | Keycloak Authorization Code with PKCE, Spring Security JWT validation, project-level authorization |
| Persistence | PostgreSQL 16, Flyway migrations, database constraints |
| Cache | Redis 7 board cache with transactional revision invalidation and database fallback |
| Events | Kafka 4.3, transactional outbox, retry handling and idempotent consumers |
| Tests | JUnit, Spring Boot Test, Testcontainers, Vitest, Playwright |
| CI | GitHub Actions for backend tests, frontend build and tests, the packaged browser scenario, and monitoring rules |
| Local delivery | Docker Compose, packaged Spring Boot API, nginx gateway for React, API and Keycloak |
| Observability | Actuator, Micrometer, Prometheus, Grafana, Alertmanager, optional OpenTelemetry tracing with Jaeger |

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

A ticket status change commits the updated ticket and an outbox event in one PostgreSQL transaction. The publisher retries delivery to Kafka. If Kafka acknowledges an event before the application records publication, a retry can deliver that event again. Consumers deduplicate activity and notifications by event ID, and the API sends an SSE signal so open browsers refresh the board. Board reads check project membership in PostgreSQL, then try Redis using the current board revision. If Redis is unavailable, PostgreSQL serves the board.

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

The optional monitoring stack tracks API availability and latency, Redis cache outcomes, connected SSE clients, Kafka outbox delivery and consumer lag. Prometheus evaluates the alert rules and Alertmanager sends firing and resolved alerts to the local Mailpit inbox. See the [monitoring guide](docs/monitoring.md) to start the stack and inspect alerts.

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

- [Redis board cache and reproducible read benchmark](docs/kanban-redis.md)
- [Event catalog](docs/event-catalog.md)
- [Sprint lifecycle](docs/sprints.md)
- [Local Prometheus and Grafana dashboard](docs/monitoring.md)
- [Local OpenTelemetry tracing with Jaeger](docs/tracing.md)
- [Membership and access revocation](docs/membership.md)
- [PostgreSQL backup and restore drill](docs/recovery.md)
- [Assignment emails in the local demo](docs/assignment-email.md)

## Deployment scope

The repository provides a loopback Docker Compose demo with fixture accounts and email captured by Mailpit. Shared deployment needs environment-specific credentials, TLS configuration and operational procedures. The included recovery drill verifies a PostgreSQL restore. Capacity and recovery targets for a shared environment still need to be measured.

Wassim Lahdoudi — Java / Spring Boot / React
