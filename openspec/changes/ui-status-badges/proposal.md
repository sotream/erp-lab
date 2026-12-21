## Why

Owner feedback: the screens look bland. Statuses (vehicle, contract, invoice, application) are plain coloured text
and the tables are monochrome.

## What Changes

- **Badge.** A shared `Badge` in `@erp/ui` shows a status as text on a tinted pill with a shape marker (dot, diamond,
  square, triangle, ring). Tones: success, warning, danger, info, neutral, accent, defined as `--tone-*` tokens.
  Fleet, Contracts, Customers (list, detail, applications) and Billing use it. Text stays the content, so screen
  readers and keyboard behaviour do not change.
- **Colour.** Table headers get an accent tint, rows with a danger, warning or success badge get a coloured left
  edge, and empty or info messages get an accent edge. Primary buttons already use the accent.
- **Contrast.** Badge text reaches 5:1 over its tint on glass and on the dialog surface (`contrast.test.ts`).
- **Home and motion.** The shell home shows one hue-accented card per module; headings get a gradient bar; table rows enter with a short fade (off for reduced motion).
- **Screenshots and docs.** Regenerate `docs/screenshots/`; `docs/accessibility.md` notes the badge rules.

Out of scope: new dependencies, light theme, charts, KPI cards (no such data on the screens today).

## Capabilities

### New Capabilities

- `ui-badges`: the shared status badge and its tones.

### Modified Capabilities

None.
