# Packaged local demo

From the repository root, with Docker running and Docker Compose 2.24.4 or newer:

```sh
docker compose -f infrastructure/docker-compose.yml -f infrastructure/compose.app.yml up --build --wait
```

Open [FlowTrack](http://localhost:8088). The local demo accounts are `alice`, `bob` and `carol`. Each has the password `flowtrack-demo`.

1. Sign in as Bob in a separate browser profile to register his account in FlowTrack.
2. Sign in as Alice, create a project and add `bob@example.test` as a member. Create a ticket and assign it to Bob.
3. Open the project in Bob's browser. Check his in-app inbox and the assignment email in [Mailpit](http://localhost:8026).
4. Move the ticket to **En cours** as Bob. Keep Alice's board open and watch the ticket move there automatically. Use the ticket's **Historique** button to see the recorded actions.

The [Kanban screenshot](images/kanban.png) and [notification screenshot](images/notifications.png) use sample data from an isolated demo.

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

The test uses port 15173 for the application and 18026 for Mailpit. It creates a unique Compose project with fresh volumes, verifies login, assignment email delivery, project isolation, live Kanban updates, sprint planning and membership changes, then removes the test stack. GitHub Actions runs this scenario on Chromium.
