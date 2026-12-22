## ADDED Requirements

### Requirement: Tenant branding

The shell SHALL apply the accent of the user's tenant through the `data-accent` attribute of `<html>` and SHALL show
the tenant's logo initials in the sidebar brand mark. It SHALL inject no inline style or style element for it.

#### Scenario: Accent and initials from the tenant

- **WHEN** `/api/me` answers a tenant with accent `ocean` and initials "AC"
- **THEN** `<html>` has `data-accent="ocean"` and the brand mark shows "AC"

#### Scenario: Missing branding falls back

- **WHEN** the tenant has no accent or an unknown one
- **THEN** no `data-accent` is set and the default logo glyph stays

#### Scenario: Every accent is readable in both themes

- **WHEN** the contrast matrix runs for every accent in the light and the dark theme
- **THEN** every text token passes 5:1 and accent-ink on accent passes 5:1

### Requirement: Tenant settings screen

The shell SHALL offer "Settings" at `/settings` to admins only, to edit the tenant name, accent (shared Select) and
logo initials.

#### Scenario: Admin sees the link and the form

- **WHEN** an admin opens the shell
- **THEN** the nav has "Settings" and `/settings` shows the heading "Tenant settings" and the fields "Name",
  "Accent" and "Logo initials", filled with the current values

#### Scenario: Other roles do not

- **WHEN** a non-admin opens the shell, or goes to `/settings`
- **THEN** there is no "Settings" link and the page is "Page not found"

#### Scenario: Save applies the look

- **WHEN** an admin changes the accent and initials and saves
- **THEN** the status says "Settings saved", `data-accent` and the brand mark change at once, and the tenant name
  chip shows the new name

#### Scenario: Server rejection is shown

- **WHEN** the gateway answers 400 or 403 on save
- **THEN** an alert says the settings were not saved and the form keeps the typed values

#### Scenario: Field errors

- **WHEN** an admin saves with an empty name or invalid initials
- **THEN** the field is `aria-invalid` with `aria-describedby` to its message, nothing is sent
