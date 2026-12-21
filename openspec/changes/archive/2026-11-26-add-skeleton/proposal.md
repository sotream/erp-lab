# Proposal

## Why

erp-lab has a brief and nothing else. Every later change (fleet, auth, contracts, billing, return) needs the same
foundation: a monorepo layout, a build for Java and TypeScript, local infrastructure, a gateway, an empty shell
that can load remotes, one shared way to run only affected tests, and a docs frame. Building that once, first,
keeps feature changes focused on the domain.

## What Changes

- Monorepo layout: `services/` (Gradle multi-project, Kotlin DSL, version catalog), `frontend/` (pnpm workspace),
  `docs/`, `scripts/`, `openspec/`.
- Toolchain pins: Java 25 (`.sdkmanrc`, Gradle toolchain), Node 26 LTS (`.nvmrc`), pnpm (`packageManager`).
- Claude Code project config: `CLAUDE.md`, `.claude/rules/` (path-scoped conventions), `.claude/agents/` (the
  process roles), `.claude/settings.json` (shared permissions).
- Docker Compose for local infrastructure: Postgres (one database per service), Kafka (KRaft, single broker),
  Keycloak (dev mode, no realm yet). Shared Dockerfiles for Spring Boot services and frontend apps, and an `app`
  profile that runs the gateway and shell in containers too.
- `gateway` service: Spring Cloud Gateway on Spring Boot 4, health endpoint, JSON 404 for unknown routes, CORS for
  the shell origin. No downstream routes yet.
- `shell` app: React + Rspack + Module Federation 2. Renders the layout, loads the list of remotes at runtime from a
  manifest, shows an empty state when there are none and an error fallback when one fails to load.
- `scripts/test-affected.sh`: runs tests only for changed Gradle projects (and their dependents) and changed pnpm
  packages (and their dependents). All agents and CI use it.
- GitHub Actions workflow, manual trigger only (`workflow_dispatch`), mode `affected` or `full`.
- Docs frame: `README.md`, `docs/` (domain overview, architecture with Mermaid), first ADRs, Playwright script that
  regenerates UI screenshots into `docs/screenshots/`.
- Private GitHub repository `sotream/erp-lab` with `main` as the base branch.

## Capabilities

### New Capabilities

- `local-environment`: one command starts and stops the local infrastructure with a database per service.
- `api-gateway`: the single HTTP entry point for the frontend; health, unknown-route handling, CORS.
- `frontend-shell`: the host app that renders the layout and loads remotes from a runtime manifest.
- `affected-tests`: one command that selects and runs only the tests touched by a change.
- `ci-workflow`: manually triggered CI that runs affected or full builds.
- `ui-screenshots`: one command that regenerates documentation screenshots from the running UI.

### Modified Capabilities

None. No specs exist yet.

## Impact

- New code: `services/gateway`, `frontend/shell`, `scripts/`, `docker-compose.yml`, `infra/docker/`,
  `.github/workflows/ci.yml`, `CLAUDE.md`, `.claude/`.
- New docs: `README.md`, `docs/`, `docs/adr/`.
- New external dependencies: Spring Boot 4, Spring Cloud (release train matching Boot 4), React, Rspack,
  Module Federation 2, Vitest, Playwright; Docker images for Postgres, Kafka, Keycloak.
- Developer machine: Java 25, Docker, Node 26, pnpm.
- GitHub: new private repo, no automatic CI runs.
