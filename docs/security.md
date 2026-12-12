# Security controls and local upgrades

The development API, PostgreSQL, Keycloak, Redis and Kafka bind to loopback. The Docker builds apply available Alpine package updates to the API, frontend, Kafka, Redis, Mailpit and Grafana images. In the packaged demo, nginx routes requests to internal containers. The bundled realm, HTTP gateway and sample credentials are intended for local use.

The API requires a signed access token from the configured Keycloak issuer with `flowtrack-api` in its audience. The frontend obtains that audience from the `flowtrack-api-audience` mapper. OpenAPI and Swagger are disabled by default. To inspect them on the loopback development API, start it with `FLOWTRACK_SWAGGER_ENABLED=true`. The packaged web origin sets a Content Security Policy that allows resources from the same origin and blocks framing.

Live board streams require project membership. Each API instance accepts up to eight streams per authenticated subject and 256 in total. The API returns HTTP 429 when either limit is reached. Streams expire after at most one minute and the browser reconnects.

## Upgrade an existing local realm

1. Pause writers and [back up the application and identity databases](recovery.md).
2. Start the updated Keycloak image against the existing database. Keycloak skips realm imports when that realm already exists.
3. In the Keycloak Admin Console, open the `flowtrack` realm and the `flowtrack-frontend` client. Under **Client scopes**, select the dedicated scope. Add an **Audience** mapper named `flowtrack-api-audience`, set **Included Custom Audience** to `flowtrack-api`, enable **Add to access token** and disable **Add to ID token**. Enable brute-force detection under the realm security defenses.
4. Reconnect to obtain a new access token. Fresh Compose databases import the mapper and brute-force protection automatically.

For a shared environment, use TLS, production Keycloak with an explicit hostname, a dedicated realm and verified identities. Issue separate credentials to the application, the identity database and operators. Restrict broker, cache, database and monitoring access to the services that need it. Rotate any development credentials previously reused on a shared network.

## Automated checks

Security CI runs a redacted Gitleaks scan against the Git history. Frontend CI runs the npm advisory audit. The container security workflow scans the packaged application and supporting images with Trivy, including the Java libraries in the API image. Its reports list known high and critical advisories by image. The image scan publishes findings for remediation while the frontend audit fails on high or critical npm findings. Review the image reports and the applicability of each finding before deploying.

The PostgreSQL Compose image uses Alpine's native su-exec package for the entrypoint's privilege drop. This removes the upstream Go gosu binary flagged by the image scan. The separate monitoring and identity images can still have upstream findings, which remain visible in the scan reports.

## Spring Framework migration

Spring Boot 4.2.0 brings Spring Framework 7.1.0. On 2026-12-08, OSV reported zero advisory matches for the 155 resolved Maven runtime dependencies, including the packages previously affected by CVE-2026-59281, CVE-2026-47890 and CVE-2026-47884. Keep the scheduled scans enabled as advisory coverage changes.

The API, Kafka event payloads and Redis board cache use Jackson 3 with the Jackson 2 compatibility defaults. The API still rejects non-integer values for integer fields. Review the existing API, outbox and cache tests when changing those settings.

- [Spring Boot migration guide](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide)
- [OSV vulnerability database](https://osv.dev/)
