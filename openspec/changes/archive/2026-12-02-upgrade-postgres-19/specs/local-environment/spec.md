## ADDED Requirements

### Requirement: Postgres runs version 19
The local Postgres SHALL be major version 19. The integration tests of every service SHALL run against the same
Postgres image and tag as the local stack.

#### Scenario: Fresh start on 19
- **WHEN** a project with no Postgres volume runs `scripts/infra.sh up`
- **THEN** Postgres reports server version 19 and the service databases exist, each owned by its own login

#### Scenario: Tests use the stack's image
- **WHEN** the Postgres image of the compose file is compared with the Postgres image of each service's tests
- **THEN** they are the same image and tag, and no test names another Postgres tag

### Requirement: Old Postgres 17 data is refused
A Postgres volume that holds Postgres 17 data SHALL NOT be started as an empty Postgres 19 database, and SHALL NOT be
changed by the attempt. `scripts/infra.sh reset` followed by `scripts/infra.sh up` SHALL start Postgres 19 on an
empty volume.

#### Scenario: Old volume refused
- **WHEN** the project's Postgres volume holds Postgres 17 data and the developer runs `scripts/infra.sh up`
- **THEN** the command exits non-zero, the Postgres container exits non-zero and its log says the data is from an
  older Postgres, and no file in the volume is added, removed or changed (the image may create the empty directories `19/docker`)

#### Scenario: Reset, then start on 19
- **WHEN** the developer runs `scripts/infra.sh reset` on that project and then `scripts/infra.sh up`
- **THEN** Postgres reports server version 19 and the service databases exist and are empty

### Requirement: Demo data on request
`scripts/infra.sh seed` SHALL insert a fixed set of demo vehicles into `fleet` and demo customers into `customer`:
10 vehicles with VINs starting `SEED` and 6 customers with emails ending `@seed.example.com`. It SHALL run only when
called, SHALL insert each demo row at most once, SHALL keep every other row, SHALL fail unless every demo row is
present afterwards, and SHALL print no value from `.env`.

#### Scenario: Seed a fresh stack
- **WHEN** the services have started once on empty databases and the developer runs `scripts/infra.sh seed`
- **THEN** the command exits zero and a signed-in fleet user lists these vehicles (VIN, make, model, status):
  - `SEED0000000000001` Volkswagen Golf, in stock
  - `SEED0000000000002` Skoda Octavia, in stock
  - `SEED0000000000003` BMW 320d, in stock
  - `SEED0000000000004` Audi A4, in stock
  - `SEED0000000000005` Toyota Corolla, in stock
  - `SEED0000000000006` Renault Clio, in stock
  - `SEED0000000000007` Tesla Model 3, in stock
  - `SEED0000000000008` Ford Focus, in service
  - `SEED0000000000009` Opel Astra, in service
  - `SEED0000000000010` Mercedes-Benz C 200, sold
- **AND** a signed-in sales user lists these customers (name, kind, email):
  - Anna Becker, person, `anna.becker@seed.example.com`
  - Jonas Weber, person, `jonas.weber@seed.example.com`
  - Maria Schmidt, person, `maria.schmidt@seed.example.com`
  - Lukas Fischer, person, `lukas.fischer@seed.example.com`
  - Nordlicht Logistik GmbH, company, registration `HRB 10101`, `nordlicht@seed.example.com`
  - Rheinblick Bau AG, company, registration `HRB 20202`, `rheinblick@seed.example.com`

#### Scenario: Seed twice
- **WHEN** the developer runs `scripts/infra.sh seed` a second time
- **THEN** the command exits zero and every demo vehicle and customer exists exactly once

#### Scenario: Seed keeps other data
- **WHEN** a vehicle and a customer were created through the app before `scripts/infra.sh seed` runs
- **THEN** both still exist unchanged next to the demo rows

#### Scenario: Seed before the services ran
- **WHEN** the service databases have no tables yet (only `scripts/infra.sh up` since the last reset) and the
  developer runs `scripts/infra.sh seed`
- **THEN** the command exits non-zero with a message that the services must start once first, no table is
  created, and no row is inserted in either database

#### Scenario: Seed with the stack stopped
- **WHEN** no Postgres container of the project runs and the developer runs `scripts/infra.sh seed`
- **THEN** the command exits non-zero with a message to start the stack first

#### Scenario: Demo rows are valid through the app
- **WHEN** the demo data is seeded
- **THEN** each demo vehicle and customer reads back through the gateway with the fields listed above, and a demo
  in-stock vehicle accepts a status change to in service through the app

#### Scenario: No seed without the command
- **WHEN** the developer runs `scripts/infra.sh reset` and `scripts/infra.sh up --app` without `seed`
- **THEN** the service databases hold no vehicle and no customer

#### Scenario: No secret in the seed output
- **WHEN** `scripts/infra.sh seed` runs, with success or with the refusal before the services ran
- **THEN** its stdout and stderr contain no value of a `*_PASSWORD` or `*_SECRET` key from `.env`
