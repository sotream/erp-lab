## Why

The local stack and every Testcontainers test run on Postgres 17. Postgres 19 is out (`postgres:19` on Docker Hub,
19.0), and the owner wants the whole project on it. The local data holds nothing worth keeping (owner decision), so
an existing machine resets once instead of migrating, and an opt-in demo seed gives the empty stack something to
look at.

## What Changes

- **Postgres 19 everywhere.** `docker-compose.yml` runs `postgres:19` and mounts the `pgdata` volume at
  `/var/lib/postgresql` (the image keeps its data in `/var/lib/postgresql/19/docker` since 18). Every Testcontainers
  Postgres in the services uses `postgres:19`, read from one constant per service; a static self-check keeps
  Compose and the constants equal.
- **BREAKING (local dev only):** a `pgdata` volume with Postgres 17 data does not start on 19. `scripts/infra.sh up`
  fails, and the Postgres container log says the data is from an older layout; the old data stays untouched. The fix
  is `scripts/infra.sh reset` once, then `scripts/infra.sh up`. This deletes the local data (owner decision).
- **Demo seed.** New `scripts/infra.sh seed` inserts ten vehicles (in stock, in service, sold) into `fleet` and six
  customers (four people, two companies) into `customer`. It runs only when called, inserts each row at most once,
  and refuses with a clear message while the services have not created their tables yet. Contracts, applications
  and billing come from using the app.
- Docs: `docs/development.md` (image table, the one-time reset, the seed), `docs/architecture.md` and
  `docs/images/architecture.svg` (Postgres 19).

No Flyway, JDBC driver or Testcontainers bump: no Flyway release lists Postgres 19 as tested yet, and 12.11.0 runs
on it with a warning (design D3). CI needs no change: it has no Postgres service, the tests start their own. No ADR:
nothing here outlives the change beyond what Compose and the docs already say.

Out of scope: moving Postgres 17 data (dump, restore, `pg_upgrade`), seeding leased vehicles, applications,
contracts or invoices, Keycloak (it keeps no database on this server), README (owner refreshes it after
development).

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `local-environment`: Postgres runs version 19 and its tests use the same image; old Postgres 17 data is refused,
  not silently replaced; `scripts/infra.sh seed` loads demo data on request.

## Impact

- `docker-compose.yml` (image, mount path), `scripts/infra.sh` (`seed`, usage line), new
  `infra/postgres/seed/fleet.sql` and `infra/postgres/seed/customer.sql`, `scripts/infra.test.sh` (new scenarios).
- `services/*/src/test/java/**/TestcontainersConfiguration.java` (one image constant per service) and the five
  billing migration tests (use the constant).
- Docs as listed above.
- The owner's machine: one `scripts/infra.sh reset` before the first `up` on 19.
