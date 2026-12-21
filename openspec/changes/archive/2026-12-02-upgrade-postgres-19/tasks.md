# Tasks

Each task is one Conventional Commit on branch `upgrade-postgres-19`, committed by the orchestrator with explicit
paths only. `[tester]` tasks are written from the specs only and must fail (red) when written, except 1.1, which
changes the test environment, not an assertion (design D4). Implementers never edit tester files; a test that looks
wrong goes back to the tester. Every implementation task gets a `code-reviewer` pass before commit. Agents run
`nvm use` and Java 25, never read or print the owner's `.env`, stop every server and container they start, use
`COMPOSE_PROJECT_NAME=erp-lab-test` for experiments, never run `scripts/infra.sh reset`, `scripts/infra.sh seed` or
`docker compose down -v` on the dev project `erp-lab`, and never touch the `erp-lab_pgdata` volume or another
project's containers or volumes. Only one agent at a time uses Docker or ports 3000-3004, 5432, 8080-8084, 9092; the
owner's stack may hold them, so any Verify step that needs them waits until the orchestrator frees them. No README or
screenshot tasks (owner decision). Run `openspec validate upgrade-postgres-19 --strict` after every edit of this
change.

## 1. Postgres 19

- [x] 1.1 [sonnet][tester] Design D4: add `public static final String POSTGRES_IMAGE = "postgres:19";` to the four
  `services/*/src/test/java/**/TestcontainersConfiguration.java`, use it in their `PostgreSQLContainer`, and replace
  the seven `new PostgreSQLContainer("postgres:17")` in the billing migration tests (`CreditNoteMigrationTest`,
  `FeeWaiverMigrationTest`, `LateReturnMigrationTest`, `FinalInvoiceMigrationTest`, `EarlyTerminationMigrationTest`)
  with `TestcontainersConfiguration.POSTGRES_IMAGE`. No assertion changes. Verify: `git grep -n 'postgres:1' services`
  shows only the four constants; `scripts/test-affected.sh` runs the four services green on Postgres 19 (Flyway
  logs the "PostgreSQL 19 is newer" warning and migrates, design D3)
- [x] 1.2 [sonnet][tester] `scripts/infra.test.sh` (header names list gets image `postgres:19` and mount
  `/var/lib/postgresql`): "Tests use the stack's image" in `STATIC` (rendered compose `postgres` image equals each
  service's `POSTGRES_IMAGE`, no other `postgres:` literal under `services/*/src/test`, `pgdata` mounted at
  `/var/lib/postgresql`); "Fresh start on 19" (`server_version_num` 19xxxx after `reset` + `up`); "Old volume
  refused" and "Reset, then start on 19": after `reset`, `docker volume create` `erp-lab-test_pgdata` with the labels
  `com.docker.compose.project=erp-lab-test` and `com.docker.compose.volume=pgdata`, initialise it with a
  `docker run -d --network none -e POSTGRES_PASSWORD=x` `postgres:17` mounted at `/var/lib/postgresql/data`, wait
  until its init has finished (`pg_isready` succeeds after the entrypoint's "init process complete" log line), then
  `docker stop` and `docker rm` it (the `cleanup` trap also `docker rm -f`s this container by its exact name before
  `infra reset`, in case the scenario fails midway); take a checksum listing of every file in the volume (read-only `--network none`
  `docker run`). Then call `bash scripts/infra.sh up` directly (not the `infra()` helper, which fails the test on a
  non-zero exit) and capture its exit code: non-zero; the project's `postgres` container exited with a non-zero
  code (`docker inspect -f '{{.State.ExitCode}}'`); `docker compose logs postgres` contains `in 18+` (the image's
  message); the file checksum listing (`find -type f`) is identical (empty `19/docker` directories are allowed) and `PG_VERSION` is `17`. Then `reset` + `up` reports 19 with empty service databases. Verify: red (compose still on 17);
  `bash -n scripts/infra.test.sh`
- [x] 1.3 [sonnet] Design D1 and D2: `docker-compose.yml` (`postgres:19`, `pgdata:/var/lib/postgresql`). Docs:
  `docs/development.md` image table row, and a short "Postgres 19" subsection under Local infrastructure: an old
  volume makes `up` fail, `docker compose logs postgres` shows the image's "in 18+" message, the fix is
  `scripts/infra.sh reset` once then `up` (deletes the local data; it also removes the Kafka and Keycloak
  containers the refused `up` started), and the Flyway warning on start is expected (design D3). Verify: `scripts/infra.test.sh` green (Docker free, never
  against `erp-lab`), every new docs command run as written against `COMPOSE_PROJECT_NAME=erp-lab-test`
- [x] 1.4 [haiku] `docs/architecture.md` (`Postgres 17` in the Mermaid subgraph label becomes `Postgres 19`) and
  `docs/images/architecture.svg` (the one `Postgres 17` text). Verify: `git grep -n 'Postgres 17\|postgres:17' --
  docs` finds only the "Postgres 19" subsection's mention of old volumes; the Mermaid block still renders (GitHub
  preview, or `npx -y @mermaid-js/mermaid-cli` on a scratch copy)

## 2. Demo seed

- [x] 2.1 [sonnet][tester] `scripts/infra.test.sh` (header names list gets `seed` and the markers: VINs starting
  `SEED`, emails ending `@seed.example.com`). Every seed check finds demo rows by these markers only, never by
  totals or ids. Infrastructure-only group: "Seed with the stack stopped" (after `stop`: non-zero, message says to
  start the stack), "Seed before the services ran" (after `reset` + `up`: non-zero, output names starting the
  services, `to_regclass('public.vehicle')` still null in `fleet` and `public.customer` in `customer`). `--app` group,
  run last, after every other `--app` scenario: "No seed without the command" (no `SEED` vehicle and no
  `@seed.example.com` customer), then a vehicle and a customer created through the shell origin and the count of
  non-demo rows noted, then "Seed a fresh stack" (each listed row with its make, model, status, name and kind),
  "Seed keeps other data" (non-demo counts unchanged, the two created rows unchanged), "Seed twice" (each marker
  row exactly once), "Demo rows are valid through the app" (signed-in reads as `fleet` and `sales`; one in-stock
  demo vehicle moved to in service through `POST /api/fleet/vehicles/{id}/status` with its `version`, then back),
  and "No secret in the seed output" (greps every `*_PASSWORD`/`*_SECRET` value of the test `.env` in the captured
  output of the success and both refusals). Verify: red (`seed` unknown); `bash -n scripts/infra.test.sh`
- [x] 2.2 [sonnet] Design D5 (owner approved in chat 2026-12-01: CLAUDE.md line 40 also lists `seed` (opt-in demo data)): `infra/postgres/seed/fleet.sql`, `infra/postgres/seed/customer.sql` (the rows of the
  spec's "Seed a fresh stack", V1 columns only for `vehicle`, derived customer keys as ASCII literals, a closing
  `do` block that raises unless `count(*) ... where id in (<the fixed UUIDs>)` is 10 or 6), `scripts/infra.sh seed` (running-postgres
  check, both table checks before any insert, then the two files; `seed` added to the header comment and to
  `USAGE`). Docs: `docs/development.md` "Demo data" subsection (what is seeded, that it needs the stack running and
  the services started once, runs only when called, can run again, and that contracts and invoices come from using
  the app) and, in the "Postgres 19" subsection, one sentence that `scripts/infra.sh seed` refills demo data after
  the reset. Review brief: no `.env` read or printed, superuser over the local socket only, every insert `on
  conflict do nothing`, values inside the API's validation rules, no locale-dependent SQL (`lower`, `upper`,
  collation), nothing seeded from `up`, init scripts or migrations. Verify: `scripts/infra.test.sh --app` green,
  `bash -n scripts/infra.sh`, `shellcheck scripts/infra.sh` if installed, the docs commands run as written against
  `COMPOSE_PROJECT_NAME=erp-lab-test`

## 3. Checks

- [x] 3.1 [orchestrator] Final checks: `scripts/test-affected.sh --full`, `scripts/infra.test.sh --app`,
  `openspec validate upgrade-postgres-19 --strict`. Rehearsal of the owner's path in `erp-lab-test` with a 17 volume
  seeded as in 1.2: `up` fails with the image's message, `reset`, `up --app`, `seed`, sign in as `fleet` and see the
  demo vehicles, then `reset` that project. Verify: all green, results noted under this task
  Results 2026-12-02: `test-affected --full` rc 0, `gradlew test --rerun-tasks` rc 0, `infra.test.sh --app` rc 0 (79 PASS),
  lint and typecheck rc 0, validate valid. Rehearsal in `erp-lab-test`: `up` on a 17 volume rc 1 with "Error: in 18+",
  `reset`, `up --app` rc 0, `seed` rc 0 (10 vehicles, 6 customers), server 19.0, final `reset`. Sign-in as `fleet` and
  reading the demo vehicles is covered by `seed_a_fresh_stack` and `demo_rows_are_valid_through_the_app`.

## Workflow follow-up

- PR notes: the Migration Plan from design.md (owner runs `stop`, `reset`, `up --app`, optionally `seed`). Local
  data is deleted on purpose.
- Push `upgrade-postgres-19` and open a PR into `main`. The owner merges.
- Archive the change after merge.
