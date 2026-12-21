# Proposal

## Why

The owner wants the ERP usable by people with disabilities and by screen reader users, WCAG 2.2 AA, and text
contrast above 5:1 everywhere. Today only text on glass has a contrast check (4.5:1), accessibility is checked by hand
and in code review, and nothing audits landmarks, headings, labels, live regions or focus.

## What Changes

- Contrast: every text, including disabled-looking text and placeholders, at least 5:1 against its real background.
  This is stricter than WCAG 1.4.3 (4.5:1, inactive controls exempt). Non-text cues (focus, control boundaries) 3:1.
- Semantic HTML is mandatory: one main landmark, named banner and navigation, skip link, one `h1` per screen and
  state, captioned tables, labelled fields, grouped radios, buttons for actions and links for navigation.
- Screen readers: current page in the navigation, a document title per screen and state, focus to the new screen's
  heading after navigation, status and alert regions announced once, field errors tied to their fields.
- WCAG 2.2 AA items that need explicit work: focus not obscured by the sticky header (2.4.11), target size 24×24
  (2.5.8), reflow at 320px (1.4.10), text spacing (1.4.12), non-text contrast (1.4.11), error identification
  (3.3.1/3.3.3), status messages (4.1.3), page language (3.1.1), forced colours and motion on/off.
- Automated audit through the shell on every screen and state: axe-core rules for WCAG 2.0-2.2 A/AA plus own checks
  for 5:1 text contrast, targets, reflow, spacing and obscured focus. The token test moves to 5:1 for every surface.
- Fixes for everything the audit finds in the shell, Fleet, Customers and Contracts.
- Not in scope: light theme, text-size settings beyond browser zoom, translations, standalone remotes (only audited
  through the shell). N/A: 3.2.6 Consistent Help (no help mechanism), 1.4.13 Content on Hover or Focus (no tooltips),
  2.5.7 Dragging Movements (no dragging). 3.3.8 Accessible Authentication is Keycloak's sign-in page, out of scope.

## Capabilities

### New Capabilities

- `accessibility`: contrast, semantics, screen reader, keyboard and WCAG 2.2 AA rules for every screen, and their
  automated checks.

### Modified Capabilities

- `frontend-shell`: "Readable text on glass" raises the bar from 4.5:1 to 5:1 for all text on glass; "Page not
  found", "No modules installed" and "Module unavailable" become headings, the last with an alert.
- `fleet-ui`: "Vehicle detail" gets the "Vehicle not found" heading and readable disabled controls.
- `customers-ui`: the search field is labelled "Search customers"; "Customer not found" and "Application not found"
  are headings.
- `contracts-ui`: "Contract not found" is a heading with its own title.

## Impact

- New package `frontend/packages/ui` (`@erp/ui`, `useScreenTitle`, `useOverflow`), MF shared singleton in the four
  `rspack.config.ts` files (shell, fleet, customers, contracts) and a `workspace:*` dependency of each.
- New package `frontend/packages/a11y-testing` (`@erp/a11y-testing`): Playwright helpers and colour math (`./color` subpath, used by the tokens test);
  dev dependency of shell, remotes and tokens. It pins `@axe-core/playwright` and `axe-core` exactly (the `axe-core`
  version is the one `@axe-core/playwright` bundles). `pnpm-lock.yaml` changes.
- Changed: tokens (colours), `base.css`, shell, Fleet, Customers and Contracts markup and CSS, every app's e2e and
  Playwright config (motion and forced-colours projects), screenshots.
- Docs: new `docs/accessibility.md`, ADR-0007 (contrast floor, focus and title approach), `docs/modules/*` for changed
  screens, `docs/development.md` (how to run the audit), `.claude/rules/frontend.md` (rules).
- CI: the full Playwright run grows by about 70 screen-states, twice (reduced and full motion); the time is measured
  at the end of the change and reported in the PR.
