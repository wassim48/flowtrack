# Local monitoring

The optional Compose overlay runs Prometheus and a provisioned Grafana dashboard. The default API configuration keeps the metrics endpoint unavailable. The `monitoring` profile enables it with a dedicated HTTP Basic account used by Prometheus.

From the repository root in PowerShell:

```powershell
$metricsPasswordFile = Join-Path $PWD 'infrastructure/monitoring/.scrape-password'
if (-not (Test-Path -LiteralPath $metricsPasswordFile)) {
    [IO.File]::WriteAllText($metricsPasswordFile, [guid]::NewGuid().ToString('N'))
}
$env:FLOWTRACK_MONITORING_PASSWORD = (Get-Content -LiteralPath $metricsPasswordFile -Raw).Trim()
$env:SPRING_PROFILES_ACTIVE = 'monitoring'
docker compose -f infrastructure/docker-compose.yml -f infrastructure/compose.monitoring.yml up -d --build
Set-Location backend/flowtrack-api
.\mvnw.cmd spring-boot:run
```

Stop an existing API process before starting it with the profile. On Linux/macOS, create the same password file with a local random value, export both variables, and run `bash mvnw spring-boot:run`. The Docker Prometheus user needs read access to the mounted file. The sample uses `host.docker.internal:8080` to reach the host API.

- [Grafana dashboard](http://localhost:3000/d/flowtrack-overview) opens as a local viewer.
- [Prometheus targets](http://localhost:9090/targets) shows the FlowTrack scrape result.

Open a project board and refresh it twice within a minute to generate cache miss and hit samples. Allow at least two scrapes for rate graphs. The pending outbox count includes new events and events waiting to retry. The oldest pending event gauge measures seconds since enqueue and reads zero when the queue is empty. Kafka retries change the next attempt time and preserve the original enqueue time. Compare the age, count and deferred-attempt graphs to distinguish a brief queue from a stalled publisher or broker problem.

The dead-letter graph shows messages published to Kafka quarantine topics over five minutes. Each consumer group can quarantine the same event independently, so the metric counts confirmed publications. Use the source topic, partition, offset and group in the message headers when investigating. [Kafka event catalog](event-catalog.md)

The monitoring UI ports bind to loopback. This setup uses HTTP for collection on the development machine and a local password file ignored by Git. A shared deployment needs its own network policy, protected dashboards, HTTPS or a private authenticated scrape network, and managed secrets.

## Alerts and first checks

Open [Prometheus Alerts](http://localhost:9090/alerts) directly or from the Grafana dashboard. Prometheus shows an alert as pending while the condition is within its waiting period and as firing once that period has elapsed.

| Alert | When it fires | What to check |
| --- | --- | --- |
| `FlowTrackScrapeUnavailable` | The scrape fails or the FlowTrack target is missing for 2 minutes. | Check [API health](http://localhost:8080/actuator/health) and the last scrape error in [Prometheus Targets](http://localhost:9090/targets). Verify the API profile and scrape credentials if the error is HTTP 401. |
| `FlowTrackOutboxDeliveryDelayed` | The API remains reachable and the oldest unpublished event is more than 5 minutes old for 1 continuous minute. | Check whether the outbox publisher is running, check Kafka health in `docker compose ps`, and look for `Kafka delivery deferred` in the API logs. After recovery, confirm the outbox drains and the alert clears. |

Alertmanager groups alerts by alert name and job, then delivers both firing and resolved notifications to [the local Mailpit inbox](http://localhost:8025). The first notification waits 10 seconds for related alerts. Changes to an existing group are sent at 30-second intervals. Unchanged alerts repeat after four hours.

Mailpit stores up to 100 messages in its Docker volume. SMTP is available to containers only, and the inbox UI binds to loopback. The local receiver uses an `example.test` address. A shared deployment needs its own SMTP relay, TLS settings, secrets, and recipients. These messages concern operational alerts. Ticket assignment notifications are managed separately by the application.

If an alert is firing and no message arrives, check Alertmanager and Mailpit logs:

```sh
docker compose -f infrastructure/docker-compose.yml -f infrastructure/compose.monitoring.yml logs alertmanager mailpit
```

The Monitoring CI workflow uses `promtool` for the scrape configuration and rule tests and `amtool` for the notification routing. The tests cover a missing target, a scrape failure and recovery, an old event with no retry errors, recovery after the queue drains, and a healthy queue with pending work. From `infrastructure`, you can repeat the rule tests locally with the image defined by Compose:

```powershell
$config = docker compose -f docker-compose.yml -f compose.monitoring.yml config --format json | ConvertFrom-Json
$image = $config.services.prometheus.image
$rulesDir = Join-Path $PWD 'monitoring/rules'
docker run --rm --entrypoint promtool --mount "type=bind,src=$rulesDir,dst=/rules,readonly" $image test rules /rules/flowtrack-alerts.test.yml
```

References include [Spring Boot Actuator endpoints](https://docs.spring.io/spring-boot/3.5/reference/actuator/endpoints.html), [Prometheus scrape configuration](https://prometheus.io/docs/prometheus/latest/configuration/configuration/), [Grafana provisioning](https://grafana.com/docs/grafana/latest/administration/provisioning/).
