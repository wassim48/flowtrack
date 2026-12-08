FROM apache/kafka:4.3.2 AS kafka
USER root
RUN apk upgrade --no-cache
USER appuser

FROM redis:7-alpine AS redis
RUN apk upgrade --no-cache

FROM axllent/mailpit:v1.34.0 AS mailpit
RUN apk upgrade --no-cache

FROM grafana/grafana:13.3.2 AS grafana
USER root
RUN apk upgrade --no-cache
USER 472
