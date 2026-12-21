# ADR 0003: Runtime remote manifest

Status: Accepted, 2026-11-26

## Context

The shell is a React host that loads one Module Federation remote per module (`fleet-mfe`, `customer-mfe`, `contract-mfe`, `billing-mfe`). Each remote is deployed on its own. If the shell lists its remotes in the Rspack config, adding or moving a remote means rebuilding and redeploying the shell too.

## Decision

The shell reads its remotes from `remotes.json` at startup, served from the shell's own origin. `frontend/shell/src/manifest.ts` validates the file and returns the entries. `frontend/shell/src/remotes.ts` registers each entry with the MF2 runtime (`registerRemotes`). The Rspack config has no `remotes` key.

Each entry has four string fields: `name`, `url` (the remote's `mf-manifest.json`), `route` (starts with `/`, not `/`) and `label` (the navigation text). Every remote exposes its root component as `./App`, and the shell loads `<name>/App`.

Alternative rejected: static `remotes` in the Rspack config. It couples every remote deployment to a shell build, which defeats independent deployment.

## Consequences

- `remotes.json` is a deployment artifact. Changing the set of modules means changing that file, not rebuilding the shell. A reload picks up the change.
- Invalid entries (missing or empty field, bad `route`) and duplicate `name` or `route` values are dropped and logged. The other entries still load. If the file is missing, not an array, or fails to parse, the shell starts with no modules and logs an error.
- A remote that fails to load shows `Module unavailable: <label>` in its route only. The other modules keep working. The failed load stays cached until the page is reloaded, so a retry needs a reload.
- Every remote must expose `./App` and must not assume another remote is loaded.
- A remote's `route` matches its sub-paths (`/fleet` and `/fleet/...`). The remote does its own routing below it.
