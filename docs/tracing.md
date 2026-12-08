# Local tracing with OpenTelemetry and Jaeger

Run the packaged demo with its tracing overlay from the repository root:

```sh
docker compose -f infrastructure/docker-compose.yml -f infrastructure/compose.app.yml -f infrastructure/compose.tracing.yml up -d --build --wait
```

Sign in to FlowTrack and create a ticket. Open [Jaeger](http://localhost:16686/), select the `flowtrack-api` service and find a recent ticket creation trace. The trace shows the HTTP server span, Kafka producer spans and the consumer spans for the same event. Allow for the exporter batch interval and the outbox polling interval.

The outbox stores only the W3C `traceparent` value next to the event. The publisher restores that context while it sends to Kafka, and Spring Kafka propagates the producer context to consumers. Existing outbox rows work with an empty trace context. Retries reuse the same stored parent, and event payloads and deduplication rules keep their existing format.

The tracing overlay enables full sampling for the local demo. Jaeger keeps traces in memory, and its UI is bound to loopback. The API sends OTLP over the Docker network. The base demo leaves OTLP export disabled.

To verify the HTTP-to-Kafka span relationship during the isolated browser scenario, set `FLOWTRACK_E2E_TRACING=true` and run `npm run test:e2e:packaged` from `frontend`. The test uses its own Jaeger instance on port 16687.
