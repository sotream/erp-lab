## ADDED Requirements

### Requirement: The database refuses a blank stored reason

The `invoice` table SHALL refuse a waived invoice whose reason is missing or consists only of spaces, by the named
check `invoice_waiver_shape_check`, so a writer other than the API cannot store a blank reason.

#### Scenario: Blank reason in the database

- **WHEN** an invoice row with waived fees above 0.00, `waivedBy` and `waivedAt` set and a reason of `''` or `'   '`
  is written directly to the database
- **THEN** the write fails on `invoice_waiver_shape_check`

#### Scenario: Existing waivers survive the migration

- **WHEN** a database at V5 with a waived invoice (reason "Goodwill") is migrated to V6
- **THEN** the invoice and its waiver are unchanged and the check is still named `invoice_waiver_shape_check`
