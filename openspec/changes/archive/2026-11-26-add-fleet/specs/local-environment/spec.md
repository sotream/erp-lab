# Spec Delta

## ADDED Requirements

### Requirement: Full stack includes Fleet
`scripts/infra.sh up --app` SHALL also build and start the fleet service (using the `fleet` database) and the Fleet
remote, each healthy before the command returns. The fleet service SHALL be reachable through the gateway and the
shell origin, and the Fleet remote SHALL serve its `mf-manifest.json` on `FLEET_MFE_PORT` (default 3001).

#### Scenario: Fleet through the shell
- **WHEN** the developer runs `scripts/infra.sh up --app`
- **THEN** `GET /api/fleet/vehicles` on the shell port returns 200 with a JSON page
- **AND** `GET /mf-manifest.json` on the Fleet remote port returns 200

#### Scenario: Remote assets load cross-origin
- **WHEN** a request for the Fleet remote's `mf-manifest.json` carries `Origin: http://localhost:3000`
- **THEN** the response allows that origin with `Access-Control-Allow-Origin`

#### Scenario: Fleet data survives a restart
- **WHEN** a vehicle is registered through the shell origin, and the developer runs `scripts/infra.sh stop` then
  `scripts/infra.sh up --app`
- **THEN** the vehicle is still listed
