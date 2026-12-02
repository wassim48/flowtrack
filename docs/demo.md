# Packaged local demo

From the repository root, with Docker running and Docker Compose 2.24.4 or newer:

```sh
docker compose -f infrastructure/docker-compose.yml -f infrastructure/compose.app.yml up --build --wait
```

Open [FlowTrack](http://localhost:8088) and sign in as `alice`, `bob`, or `carol`. Each account uses the local demo password `flowtrack-demo`. Sign in once as each account you want to add to a project so FlowTrack registers their identity. To try assignment, create a project as Alice, add `bob@example.test` as a member, and assign him a ticket. Bob can open that project in a separate browser profile.

The demo uses its own Docker project and volumes. The gateway binds to loopback. It serves the React build and proxies API, SSE, and Keycloak requests on the same origin. The API checks the browser-facing token issuer and fetches public signing keys over the Docker network. PostgreSQL, Redis, Kafka, Keycloak and the API use internal container ports. This local configuration includes public demo credentials.

Use `FLOWTRACK_PORT` to select another host port before starting a new demo project. Keycloak imports the configured redirect URLs on a fresh database. Keep the port stable for an existing demo database. Use the same address and port when opening the app and when running Compose.

To stop the demo and retain its data:

```sh
docker compose -f infrastructure/docker-compose.yml -f infrastructure/compose.app.yml down
```

The development setup and the optional monitoring stack have their own instructions in the [README](../README.md) and [monitoring guide](monitoring.md).

## Automated browser check

From `frontend`, with Node 22 and Docker running:

```sh
npm ci
npx --no-install playwright install chromium
npm run test:e2e:packaged
```

The test uses port 15173 and a unique Compose project with fresh volumes. It verifies login, assignment, project isolation, live Kanban updates, sprint planning and membership changes, then removes the test stack. GitHub Actions runs this scenario on Chromium.
