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

FROM postgres:16-alpine AS postgres
# Use Alpine’s privilege-drop helper directly and remove the redundant Go binary.
RUN apk upgrade --no-cache \
    && apk add --no-cache su-exec \
    && test -x /sbin/su-exec \
    && sed -i 's|exec gosu postgres|exec /sbin/su-exec postgres|' \
        /usr/local/bin/docker-entrypoint.sh \
        /usr/local/bin/docker-ensure-initdb.sh \
        /usr/local/bin/docker-enforce-initdb.sh \
    && rm /usr/local/bin/gosu /usr/local/bin/su-exec
