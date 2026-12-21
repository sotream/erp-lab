## ADDED Requirements

### Requirement: Local secrets are generated
`scripts/init-env.sh` SHALL create `.env` from `.env.example`. Every key whose name ends in `_PASSWORD` or `_SECRET`
SHALL get a new random value of 32 characters drawn from letters and digits only, different for each key and on
each run. Every other key, comment and blank line SHALL be copied as it is, in the same order. `.env` SHALL be
readable and writable by its owner only (mode 600). `.env.example` SHALL keep its throwaway values.

#### Scenario: First setup
- **WHEN** there is no `.env` and a developer runs `scripts/init-env.sh`
- **THEN** `.env` exists, has every key of `.env.example` once and in the same order, the command exits 0, and no
  temporary file is left in the repo root

#### Scenario: Secrets are random letters and digits
- **WHEN** `scripts/init-env.sh` has created `.env`
- **THEN** every key ending in `_PASSWORD` or `_SECRET` has a 32-character value of `A-Z`, `a-z` and `0-9` only,
  no two of them are equal, and none equals its value in `.env.example`

#### Scenario: Other keys copied
- **WHEN** `scripts/init-env.sh` has created `.env`
- **THEN** every key that does not end in `_PASSWORD` or `_SECRET` (for example `KEYCLOAK_ADMIN`, `SHELL_PORT`,
  `ERP_RATE_LIMIT_WRITES_PERIOD`) has exactly its `.env.example` value

#### Scenario: New values on every run
- **WHEN** `scripts/init-env.sh` runs twice, with `.env` removed in between
- **THEN** each generated key has a different value the second time

#### Scenario: Owner-only file
- **WHEN** `scripts/init-env.sh` has created `.env`, whatever the caller's umask
- **THEN** the mode of `.env` is 600

#### Scenario: openssl absent
- **WHEN** there is no `.env`, `openssl` is not on `PATH`, and a developer runs `scripts/init-env.sh`
- **THEN** the command exits non-zero with a message that names `openssl`, creates no `.env`, leaves no temporary
  file in the repo root and prints no generated value

#### Scenario: No temporary file after a failure
- **WHEN** `scripts/init-env.sh` fails after it started writing (for example `.env` appears before it is created)
- **THEN** no temporary file is left in the repo root

### Requirement: An existing .env is never overwritten
Without `--missing`, `scripts/init-env.sh` SHALL leave an existing `.env` untouched, print a message on stderr that
names `--missing`, and exit non-zero. Any other argument SHALL print the usage on stderr and exit non-zero without
touching `.env`.

#### Scenario: Refused when .env exists
- **WHEN** `.env` exists and a developer runs `scripts/init-env.sh`
- **THEN** the command exits non-zero, stderr says `.env` exists and names `--missing`, and `.env` is byte for byte
  unchanged

#### Scenario: Concurrent create does not clobber
- **WHEN** `.env` does not exist when `scripts/init-env.sh` starts but another process creates it before the script
  puts its own `.env` in place
- **THEN** the command exits non-zero, the other process's `.env` is byte for byte unchanged, and no temporary file
  is left in the repo root

#### Scenario: Unknown argument
- **WHEN** a developer runs `scripts/init-env.sh --force`
- **THEN** the command prints the usage on stderr, exits non-zero, and creates or changes no `.env`

### Requirement: Missing keys are added to an older .env
`scripts/init-env.sh --missing` SHALL append to `.env` only the keys that `.env.example` has and `.env` lacks, in
their `.env.example` order, generating values for the `_PASSWORD` and `_SECRET` ones and copying the others. It SHALL
not change, reorder or remove any line already in `.env`, and SHALL leave `.env` with mode 600.
With nothing missing
it SHALL change nothing and exit 0. Without an `.env` it SHALL exit non-zero and tell the developer to run the script
without `--missing`.

#### Scenario: Older .env without the Kafka keys
- **WHEN** `.env` has every key except `KAFKA_ADMIN_PASSWORD`, `FLEET_KAFKA_PASSWORD`, `CONTRACT_KAFKA_PASSWORD` and
  `BILLING_KAFKA_PASSWORD`, and a developer runs `scripts/init-env.sh --missing`
- **THEN** the old lines of `.env` are unchanged at its start, the four keys follow once each with generated
  32-character letters-and-digits values, and the command exits 0

#### Scenario: Missing plain key copied
- **WHEN** `.env` lacks `GRAFANA_PORT` and `GRAFANA_ADMIN_PASSWORD` and a developer runs `scripts/init-env.sh --missing`
- **THEN** `GRAFANA_PORT` is appended with its `.env.example` value and `GRAFANA_ADMIN_PASSWORD` with a generated one

#### Scenario: Values the developer set are kept
- **WHEN** `.env` sets `POSTGRES_PASSWORD=my-own` and `SHELL_PORT=3010` and a developer runs
  `scripts/init-env.sh --missing`
- **THEN** `.env` still has `POSTGRES_PASSWORD=my-own` and `SHELL_PORT=3010`, each once

#### Scenario: Nothing missing
- **WHEN** `.env` already has every key of `.env.example` and a developer runs `scripts/init-env.sh --missing`
- **THEN** `.env` is byte for byte unchanged and the command exits 0

#### Scenario: No .env to upgrade
- **WHEN** there is no `.env` and a developer runs `scripts/init-env.sh --missing`
- **THEN** the command exits non-zero, says to run `scripts/init-env.sh` without `--missing`, and creates no `.env`

#### Scenario: Upgrade tightens the mode
- **WHEN** `.env` has mode 644 and lacks one key, and a developer runs `scripts/init-env.sh --missing`
- **THEN** the mode of `.env` is 600 afterwards

### Requirement: Upgrade warns about database passwords
When `scripts/init-env.sh --missing` appends `POSTGRES_PASSWORD` or a key ending in `_DB_PASSWORD`, it SHALL warn on
stderr, naming those keys but not their values, that an existing Postgres volume keeps its old passwords until
`scripts/infra.sh reset` or an `ALTER ROLE`.

#### Scenario: Database password appended
- **WHEN** `.env` lacks `BILLING_DB_PASSWORD` and a developer runs `scripts/init-env.sh --missing`
- **THEN** `BILLING_DB_PASSWORD` is appended with a generated value, stderr names `BILLING_DB_PASSWORD` and says an
  existing Postgres volume needs `scripts/infra.sh reset` or an `ALTER ROLE`, and the value appears in neither stdout
  nor stderr

#### Scenario: No warning without a database password
- **WHEN** `.env` lacks only the four Kafka passwords and a developer runs `scripts/init-env.sh --missing`
- **THEN** stderr carries no Postgres warning

### Requirement: Secret values are never printed
`scripts/init-env.sh` SHALL never write a generated or existing secret value to stdout or stderr, in any mode or
error path. It MAY print key names.

#### Scenario: Output of a first setup
- **WHEN** `scripts/init-env.sh` creates `.env`
- **THEN** none of the generated values in `.env` appears in the command's stdout or stderr

#### Scenario: Output of an upgrade
- **WHEN** `scripts/init-env.sh --missing` appends generated keys
- **THEN** stdout names the appended keys and contains none of their values, and no value already in `.env` appears
  in stdout or stderr

### Requirement: The first start creates .env with generated secrets
When `.env` is missing, `scripts/infra.sh` SHALL create it through `scripts/init-env.sh` before it runs any Compose
command, so a fresh checkout never starts on the throwaway values of `.env.example`. When `.env` exists,
`scripts/infra.sh` SHALL not touch it.

#### Scenario: Up without .env
- **WHEN** there is no `.env` and a developer runs `scripts/infra.sh up`
- **THEN** `.env` exists with mode 600 and generated values for every `_PASSWORD` and `_SECRET` key before the first
  Compose command runs

#### Scenario: Up with an existing .env
- **WHEN** `.env` exists and a developer runs `scripts/infra.sh up`, `stop` or `reset`
- **THEN** `.env` is byte for byte unchanged
