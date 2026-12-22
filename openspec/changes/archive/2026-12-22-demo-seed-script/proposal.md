# Generated demo data for both tenants

## Why
`scripts/infra.sh seed` inserts fixed vehicles and customers for `acme` only: no `beta`, no contracts, no invoices.

## What Changes
- `scripts/seed-demo.sh`: generated data for `acme` and `beta` through the gateway API, with backdated history.
- `infra.sh seed` stays as it is.

## Impact
Developer tooling only. Bash, like the other scripts; needs `curl` and `jq`.
