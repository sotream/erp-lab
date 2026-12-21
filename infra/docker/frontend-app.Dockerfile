# Build from repo root: docker build -f infra/docker/frontend-app.Dockerfile --build-arg APP=shell .
FROM node:26-alpine AS build
ARG APP
ARG APP_DIR=${APP}
# keep in sync with packageManager in frontend/package.json
RUN npm i -g pnpm@12.21.0
WORKDIR /repo/frontend
COPY frontend/ ./
RUN pnpm install --frozen-lockfile
RUN pnpm --filter ${APP} build

FROM nginxinc/nginx-unprivileged:alpine
ARG APP
ARG APP_DIR=${APP}
# the image renders /etc/nginx/templates/*.template with envsubst; only ERP_* vars, so $uri etc. survive
ENV ERP_GATEWAY_URL=http://gateway:8080 ERP_KEYCLOAK_URL=http://keycloak:8080 NGINX_ENVSUBST_FILTER=ERP_ ERP_REMOTE_ORIGINS=""
COPY infra/docker/nginx-spa.conf /etc/nginx/templates/default.conf.template
COPY infra/docker/security-headers.conf /etc/nginx/snippets/security-headers.conf
# --chmod=755: the entrypoint sources *.envsh only if executable
COPY --chmod=755 infra/docker/15-erp-remote-origins.envsh /docker-entrypoint.d/15-erp-remote-origins.envsh
COPY --from=build /repo/frontend/${APP_DIR}/dist /usr/share/nginx/html
EXPOSE 8080
