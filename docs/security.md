# Security controls and local upgrades

The development API, PostgreSQL, Keycloak, Redis and Kafka bind to loopback. The Docker builds apply available Alpine package updates to the API, frontend, Kafka, Redis, Mailpit and Grafana images. In the packaged demo, nginx routes requests to internal containers. The bundled realm, HTTP gateway and sample credentials are intended for local use.

The API requires a signed access token from the configured Keycloak issuer with `flowtrack-api` in its audience. The frontend obtains that audience from the `flowtrack-api-audience` mapper. OpenAPI and Swagger are disabled by default. To inspect them on the loopback development API, start it with `FLOWTRACK_SWAGGER_ENABLED=true`. The packaged web origin sets a Content Security Policy that allows resources from the same origin and blocks framing.

## Upgrade an existing local realm

1. Pause writers and [back up the application and identity databases](recovery.md).
2. Start the updated Keycloak image against the existing database. Keycloak skips realm imports when that realm already exists.
3. In the Keycloak Admin Console, open the `flowtrack` realm and the `flowtrack-frontend` client. Under **Client scopes**, select the dedicated scope. Add an **Audience** mapper named `flowtrack-api-audience`, set **Included Custom Audience** to `flowtrack-api`, enable **Add to access token** and disable **Add to ID token**. Enable brute-force detection under the realm security defenses.
4. Reconnect to obtain a new access token. Fresh Compose databases import the mapper and brute-force protection automatically.

For a shared environment, use TLS, production Keycloak with an explicit hostname, a dedicated realm and verified identities. Issue separate credentials to the application, the identity database and operators. Restrict broker, cache, database and monitoring access to the services that need it. Rotate any development credentials previously reused on a shared network.

## Automated checks

Frontend CI runs the npm advisory audit. The container security workflow scans the packaged application and supporting images with Trivy, including the Java libraries in the API image. Its reports list known high and critical advisories by image. The image scan publishes findings for remediation while the frontend audit fails on high or critical npm findings. Review the image reports and the applicability of each finding before deploying.

## Spring Framework follow-up

Spring Boot 3.5.16 is the final open-source patch of that line. The current Maven advisory scan reports CVE-2026-59281, CVE-2026-47890 and CVE-2026-47884 for Spring Framework 6.2.19. Their documented prerequisites involve HTML-escaped error rendering, SSE view fragments and XSLT view rendering. FlowTrack returns validation errors as JSON and uses SSE only for data signals. The application does not configure XSLT views. Keep these findings visible in the reports and plan the migration to a supported Spring Boot line.

- [Spring Boot 3.5 maintenance status](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/)
- [CVE-2026-59281](https://github.com/advisories/GHSA-549f-4rpc-3rw9)
- [CVE-2026-47890](https://github.com/advisories/GHSA-j9f9-w8pj-32f8)
- [CVE-2026-47884](https://github.com/advisories/GHSA-pc63-qcmh-9cmg)
