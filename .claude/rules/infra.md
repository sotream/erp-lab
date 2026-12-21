---
paths:
  - "docker-compose.yml"
  - "infra/**"
  - "scripts/**"
  - ".github/**"
---

# Infra, scripts and CI rules

- Local credentials live in `.env` (git-ignored), copied from `.env.example`. Never commit real secrets.
- Every compose service has a healthcheck. `scripts/infra.sh up` must return only when all are healthy.
- Dockerfiles in `infra/docker/` are shared per kind (Spring service, frontend app) and take the app name as a
  build arg. Do not add a per-app Dockerfile unless the change's design explains why.
- Runtime images run as a non-root user.
- Nothing is left running or lying around: `scripts/infra.sh stop` removes containers and networks (volumes stay),
  `reset` removes volumes too, one-off `docker run` uses `--rm`, test stacks reset themselves on exit (trap), and
  Testcontainers runs without reuse so Ryuk cleans up.
- `scripts/infra.test.sh` uses its own compose project (`erp-lab-test`) and never touches the dev stack's volumes.
- Agents never run `scripts/infra.sh reset` (or `docker compose down -v`) against the dev project `erp-lab`. It
  deletes the owner's local data. For experiments, export `COMPOSE_PROJECT_NAME=erp-lab-test` first.
- Scripts are bash with `set -euo pipefail`. Each script with logic has a `*.test.sh` self-check next to it.
- CI runs on `pull_request`, push to `main` and `workflow_dispatch`, with `contents: read` and no secrets. Do not
  add `schedule` or `pull_request_target` triggers. Pin actions to commit SHAs.
