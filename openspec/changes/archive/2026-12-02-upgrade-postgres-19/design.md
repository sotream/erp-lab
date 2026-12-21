## Context

See proposal.md for the why. Facts the decisions build on (checked on 2026-12-01):

- `postgres:17` (17.12): `PGDATA=/var/lib/postgresql/data`, `VOLUME /var/lib/postgresql/data`. Compose mounts
  `pgdata:/var/lib/postgresql/data`, so the 17 cluster sits at the volume root.
- `postgres:19` (19.0-2.pgdg13+1): `PGDATA=/var/lib/postgresql/19/docker`, `VOLUME /var/lib/postgresql`. A volume
  mounted at the old path would be ignored (data would land in an anonymous volume).
- Tried on a throwaway volume: 17 data at the volume root, mounted into `postgres:19` at `/var/lib/postgresql`. The
  entrypoint exits 1 before `initdb` with "Error: in 18+, these Docker images are configured to store database data
  in a format which is compatible with "pg_ctlcluster" ... there appears to be PostgreSQL data in:
  /var/lib/postgresql ... upgrading the Docker image without upgrading the underlying database". It only creates the empty
  directories `19/docker`; no file of the old cluster is added, removed or changed.
- Spring Boot 4.2.0 manages Flyway 12.11.0, `org.postgresql:postgresql` 42.7.14 and Testcontainers 2.0.5.
- Keycloak runs `start-dev` without a `KC_DB` setting: its own embedded dev database, nothing on this Postgres.
- CI has no Postgres service; tests start Testcontainers.
- `postgres:17` appears in compose, `docs/development.md`, four `TestcontainersConfiguration.java` and five billing
  migration tests (seven `new PostgreSQLContainer("postgres:17")` calls).
- Seed targets: `fleet.vehicle` and `customer.customer` are created by Flyway when the service first starts
  (`scripts/infra.sh up` alone leaves the service databases empty). Registering a vehicle or a customer writes no
  outbox event and nothing else holds a copy: customer-service, contract-service and billing-service read vehicles
  and customers over HTTP. `LEASED` needs a `contract_id` and a lease start (check constraints) and belongs to a
  contract in contract-service, so it cannot be seeded alone. `IN_SERVICE` and `SOLD` need nothing else. The
  customer table stores derived keys: `email_key` = lower-case email, `registration_key` = registration number
  without spaces in upper case, `sort_name` = lower-case "last first" or company name.

## Goals / Non-Goals

**Goals:**

- Postgres 19 in Compose and in every test, bumped in one line per place.
- An old 17 volume never turns into a silently empty 19 database.
- A one-command way to fill a fresh stack with consistent demo data.

**Non-Goals:**

- Keeping or moving Postgres 17 data.
- Seeding anything that needs a saga or a second service (leased vehicles, applications, contracts, invoices).
- Running the seed from `up`, from the init scripts or from Flyway.

## Decisions

### D1. Same volume name, new mount path

`postgres` gets `image: postgres:19` and `pgdata:/var/lib/postgresql`. Keeping the name `pgdata` keeps `stop`,
`reset`, the docs and the self-checks as they are. Alternative: a new volume `pgdata19`. Rejected now that no data
is migrated: it only adds a second volume to explain and remove.

### D2. Old 17 data: rely on the image's refusal, no check in `infra.sh`

The image refuses the old layout itself, before `initdb`, with an error that names the cause (Context). `up --wait`
then exits non-zero because the `postgres` container exits (Kafka and Keycloak may already run). `docs/development.md`
shows the symptom, where to read the message (`docker compose logs postgres`) and the fix (`scripts/infra.sh
reset`, which also removes the Kafka and Keycloak containers the refused `up` started, then `up`). Alternative: a check
in `infra.sh up` that looks for `PG_VERSION` at the volume root and prints "old Postgres 17 data: run
scripts/infra.sh reset". Rejected: it needs the project name, a label lookup and a one-off container to say what the
image already says, and the image never writes to the old data.

### D3. Flyway, driver, Testcontainers: no bump

Flyway 12.11.0 (from the Boot BOM) and the newest release, 13.13.0, both call
`recommendFlywayUpgradeIfNecessaryForMajorVersion("18")`: on 19 they log one warning ("Flyway upgrade recommended:
PostgreSQL 19 is newer than this version of Flyway and support has not been tested") and migrate normally. A bump
buys nothing and leaves the BOM. JDBC 42.7.14 speaks the same protocol to 19. Testcontainers 2.0.5's
`PostgreSQLContainer` takes any `postgres` tag. The service test suites on 19 (all migrations, including the five
billing migration tests that go from an old version to the latest) are the proof.

### D4. One Testcontainers image constant per service

Each `TestcontainersConfiguration` gets `public static final String POSTGRES_IMAGE = "postgres:19";` and uses it;
the billing migration tests use `TestcontainersConfiguration.POSTGRES_IMAGE`. Alternative: one shared constant in
`messaging` test fixtures or a Gradle property. Rejected: four one-line edits versus new `java-test-fixtures`
plumbing or system-property wiring. A static check in `scripts/infra.test.sh` asserts that the Compose image equals
every service constant and that no other `postgres:` literal exists under `services/*/src/test`.

These files are tester-owned test code, so the tester makes this edit (task 1.1). It is expected green: it changes
the environment, not the assertions (same exception as `polish-platform` 3.1).

### D5. Seed: idempotent SQL through the running container

`scripts/infra.sh seed`, all over the container's local socket (trust) as `postgres`, so no password is read,
passed or printed:

1. `docker compose ps --status running -q postgres` empty: print "start the stack first (scripts/infra.sh up
   --app)" and exit 1.
2. Before inserting anything, `psql -tAc "select to_regclass('public.vehicle') is not null"` on `fleet` and the
   same for `public.customer` on `customer`. Either false: print "no <table> table yet: start the services once
   (scripts/infra.sh up --app, or bootRun) so Flyway creates it" and exit 1, so nothing is half seeded.
3. For `fleet` then `customer`:

   ```bash
   docker compose exec -T postgres psql -v ON_ERROR_STOP=1 -q -U postgres -d "$db" < "infra/postgres/seed/$db.sql"
   ```

Each file inserts rows with fixed UUIDs and `on conflict do nothing` (no target, so the `vin`, `email_key` and
`registration_key` unique indexes count too), and ends with a `do` block that raises unless all of its seed rows
are present by their fixed UUIDs (`count(*) ... where id in (...)` equals 10 vehicles or 6 customers; the
markers stay the tests' filter). So a
conflict with a foreign row that hides a seed row fails the command instead of passing quietly.

Fleet inserts only the V1 columns (`id, vin, make, model, year, list_price, mileage_km, status, version,
created_at`); `contract_id`, `lease_start_date` and `lease_start_km` stay at their null default, which the check
constraints require for every status but `LEASED`. VINs are `SEED` plus 13 digits (`SEED0000000000001` to
`...0010`): they match the API's `[A-HJ-NPR-Z0-9]{17}` (`DEMO` would not: no `O`) and never clash with the
self-checks' `TST` VINs. Years 2021 to 2025, list prices 18 000 to 65 000 EUR with two decimals, mileage 0 to
80 000 km. The rows are listed in the spec ("Seed a fresh stack").

Customer: 4 `PERSON` with adult birth dates and 2 `COMPANY` with a registration number containing a space, names
ASCII-only, emails `<name>@seed.example.com`. The derived columns are written as literals (`email_key`,
`registration_key` like `HRB10101`, `sort_name` like `becker anna`), computed by hand the way `Customer.java` does,
so nothing depends on the database's locale or collation. No applications.

Alternative: seed through the gateway API. Rejected: it needs a signed-in session, so the dev password from `.env`,
and a running app stack, for rows that no event or other service depends on. If a later change adds an event on
registration, the seed moves to the API then.

The seed never runs from `up`, the init scripts or a migration: the self-checks and the stack e2e expect empty
databases after `reset`.

## Risks / Trade-offs

- [The owner runs `up` on the old volume and only sees "container exited"] → `docs/development.md` names the
  message and the fix; the data is not touched, so nothing is lost by trying.
- [`reset` deletes the local data] → Owner decision; the seed refills the demo part.
- [Seed SQL drifts from a later migration] → The `--app` self-check runs the seed against the real migrated schema
  and reads the rows back through the API, so drift fails a test.
- [Seed rows skip API validation] → The values are chosen inside the API's rules (D5) and the self-check reads them
  through the API.
- [Flyway warning on every start] → Accepted until a Flyway release lists 19 (D3).

## Migration Plan

Owner, once, after merging: `scripts/infra.sh stop`, `scripts/infra.sh reset`, `scripts/infra.sh up --app`, then
`scripts/infra.sh seed` if demo data is wanted. Rollback: check out the previous commit, `reset`, `up` (17 cannot
read a 19 volume either). Agents never run `reset` or `seed` on the `erp-lab` project; the owner does.
