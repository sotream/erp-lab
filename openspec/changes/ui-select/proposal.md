## Why

Owner feedback: native `<select>` dropdowns (e.g. the "All statuses" filter) have the chevron glued to the right
edge, and the open list cannot be styled. The look differs per browser and OS.

## What Changes

- **Shared `Select`** in `@erp/ui`, built on Base UI Select (headless). It replaces every native `<select>`:
  the status filters of Fleet, Contracts, Customers (applications) and Billing, the application form vehicle
  picker, and the swap dialog replacement picker.
- **Look.** Same height, radius and border as the text controls, a chevron icon with inner padding, a list with
  hover, selected (check mark) and focus states, a disabled state and an error state. A6a tokens only, light and dark.
- **Dialogs.** The list is portaled into the enclosing modal `<dialog>`; a top-layer dialog hides anything portaled
  to `<body>`.
- **CSP.** The strict `style-src 'self'` stays. Radix Select was tried first and dropped: its scroll lock injects an
  inline `<style>`. Base UI is used with `CSPProvider disableStyleElements`.
- **Tests.** `@erp/ui/testing` (Vitest) and `@erp/ui/e2e` (Playwright) helpers open the list and pick an option by name.
  Unit and e2e tests that used `fireEvent.change` or `selectOption` use them.
- **Screenshots.** Regenerated.

Out of scope: multi-select, search inside the list, grouped options.

## Capabilities

### New Capabilities

- `ui-select`: the shared select control.

### Modified Capabilities

None.
