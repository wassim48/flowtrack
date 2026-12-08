FROM node:22-bookworm-slim AS build
WORKDIR /build
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci
COPY index.html tsconfig.json ./
COPY src/ src/
RUN VITE_API_URL="" VITE_KEYCLOAK_URL=/auth npm run build

FROM ghcr.io/nginx/nginx-unprivileged:1.30.8-alpine-slim
USER root
RUN apk upgrade --no-cache
USER 101
COPY docker/default.conf /etc/nginx/conf.d/default.conf
COPY --from=build /build/dist/ /usr/share/nginx/html/
