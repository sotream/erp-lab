# Generated demo data for both tenants

## Why
`scripts/infra.sh seed` inserts fixed vehicles and customers for `acme` only: no `beta`, no contracts, no invoices.

## What Changes
- `scripts/seed-demo.py`: generated data for `acme` and `beta` through the gateway API, with backdated history.
- `infra.sh seed` stays as it is.

## Impact
Developer tooling only. Python (standard library) instead of the bash convention in `.claude/rules/infra.md`: a
cookie and CSRF sign-in plus JSON handling is not practical in bash.
