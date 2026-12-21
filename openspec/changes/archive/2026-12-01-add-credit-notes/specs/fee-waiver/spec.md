## MODIFIED Requirements

### Requirement: Waiver checks run in a fixed order

Checks SHALL run in this order: 401; 403 (a role other than `accountant` or `admin`, or a token whose
`preferred_username` is missing, blank or longer than 255 characters), before the body is read; 400 for a malformed
body; 422 on the fields (unknown fields, wrong types, `reason` absent, null, blank or longer than 500 characters after
trimming, or made only of invisible characters, `version` missing); 404; 409 (stale version, or an invoice that
cannot be waived).

#### Scenario: Invalid fields

- **WHEN** waivers are sent without `reason`, with `"reason": null`, with reason "   ", with a reason of 501
  characters, with an array as reason (`["x"]`), without `version`, and with an unknown field `amount`
- **THEN** each answer is 422 problem+json naming the field, and nothing changes

#### Scenario: Reason of invisible characters only

- **WHEN** waivers on an overdue invoice with fees have reasons made only of U+00A0, of U+200B, of U+FEFF, of U+2003,
  or of a mix of them with spaces
- **THEN** each answer is 422 naming `reason`, and nothing changes

#### Scenario: Malformed body

- **WHEN** a waiver body is not valid JSON
- **THEN** the response is 400 problem+json "Malformed request body" and nothing changes

#### Scenario: Longest reason

- **WHEN** a waiver has a reason of 500 characters
- **THEN** the response is 200

#### Scenario: Validation before existence

- **WHEN** a waiver with a blank reason names an unknown invoice id
- **THEN** the response is 422

#### Scenario: Unknown invoice

- **WHEN** a valid waiver names an invoice id that does not exist
- **THEN** the response is 404

#### Scenario: Stale version

- **WHEN** a waiver carries a version other than the stored one, for example a page opened yesterday before the
  night's job charged a fee
- **THEN** the response is 409 and nothing changes

#### Scenario: Token without a usable username

- **WHEN** a token with the role `accountant` has no `preferred_username`, a blank one, or one of 256 characters, and
  sends an invalid body
- **THEN** the response is 403 and the version is unchanged
