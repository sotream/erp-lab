## Why

Round 1 (status badges, tinted headers) read as a small polish. The owner wants a redesign that impresses on first
open while staying clean and professional: a premium dark glass look, a real dashboard, figures above every list and
purposeful motion.

## What Changes

- **Look.** Dusk stays, dark only. A signature gradient (electric indigo to cyan, `--grad-accent`) marks primary
  buttons, the active nav item, the avatar, KPI card rims and focus halos; amber (`--color-amber`) is the warm highlight. The
  backdrop fields drift slowly. Panes get a 1px translucent edge, lift shadows and a 18px blur. Dialogs and sheets get
  a frosted backdrop and a lit rim.
- **Type.** Sora (SIL OFL, self-hosted Latin subset) for headings and big numbers; Inter stays for body and tables.
  Money and mileage use tabular figures.
- **Shell.** Sidebar with icons, gradient active pill and glow, a collapsed state, a breadcrumb, an avatar and role
  chip in the header.
- **Home.** A dashboard of large glass module cards with a description and a live count. Counts come from list
  endpoints the modules already serve; a manifest entry names the URL (`count`) and the shell reads `total`.
- **KPI strips.** Fleet, Customers, Contracts and Billing lists show a strip of figure cards (count-up numbers, chips,
  a sparkline, a segment bar with a text legend) computed from the page the screen already loaded. No new request.
- **Details.** Skeleton shimmer, staggered entrances, route fade, sticky table headers with hover highlight, empty
  states with an inline SVG illustration, pressed button states. Motion animates transform and opacity only and is
  off under `prefers-reduced-motion`; `prefers-reduced-transparency` turns glass into solid panes.
- **Screenshots and docs.** Regenerate `docs/screenshots/` and the README hero (dashboard and a list with its KPI
  strip); update the accessibility and architecture docs.

Out of scope: light theme, new backend endpoints, a command palette (the nav already reaches every module in one
click), charts beyond the sparkline and segment bar, new dependencies.

## Capabilities

### New Capabilities

- `ui-dashboard`: the dashboard home, KPI strips, shell chrome and motion rules.

### Modified Capabilities

- `ui-typeface`: a second face (Sora) for display text.
