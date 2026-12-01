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
docker compose -f infrastructure/docker-compose.yml -f infrastructure/compose.monitoring.yml up -d
Set-Location backend/flowtrack-api
.\mvnw.cmd spring-boot:run
```

Stop an existing API process before starting it with the profile. On Linux/macOS, create the same password file with a local random value, export both variables, and run `bash mvnw spring-boot:run`. The Docker Prometheus user needs read access to the mounted file. The sample uses `host.docker.internal:8080` to reach the host API.

- [Grafana dashboard](http://localhost:3000/d/flowtrack-overview) opens as a local viewer.
- [Prometheus targets](http://localhost:9090/targets) shows the FlowTrack scrape result.

Open a project board and refresh it twice within a minute to generate cache miss and hit samples. Allow at least two scrapes for rate graphs. The pending outbox count includes new events and events waiting to retry. Compare it with the deferred-attempt graph to distinguish a brief queue from sustained delivery trouble. PostgreSQL is the source of truth for this gauge, so each scrape performs one count of unpublished rows.

Both UI ports bind to loopback. This setup uses HTTP for collection on the development machine and a local password file ignored by Git. A shared deployment needs its own network policy, protected dashboards, HTTPS or a private authenticated scrape network, and managed secrets.

References include [Spring Boot Actuator endpoints](https://docs.spring.io/spring-boot/3.5/reference/actuator/endpoints.html), [Prometheus scrape configuration](https://prometheus.io/docs/prometheus/latest/configuration/configuration/), [Grafana provisioning](https://grafana.com/docs/grafana/latest/administration/provisioning/).
