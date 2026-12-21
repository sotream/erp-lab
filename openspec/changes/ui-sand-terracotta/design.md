## Decisions

**D1. Token names stay, values change.** Remotes style themselves with `--color-paper*`, `--color-ink*`, `--color-muted`,
`--color-accent*`, `--color-rule`, `--radius-*`, `--shadow-card`. Those names keep their role (page, surface, text,
accent) and take A6a values, so the four remotes need no rename. New names: `--color-rule-strong`, `--color-danger`,
`--color-data`, `--color-marker`, `--color-link`, `--hover`, `--overlay`, and the `--ink-*` set for the sidebar.
`--color-accent-2` (apricot) became `--color-danger`.

**D2. Theme switch.** `html[data-theme]` is set by the shell before first render from `localStorage` (`erp.theme`) or
`prefers-color-scheme`. Remotes served on their own default to light. No script in the HTML, so the CSP stays.

**D3. Contrast is held at 5:1, not the mockup's 4.5:1.** The repo rule is stricter than WCAG AA. Three mockup values
missed it and were darkened a step: muted text `#6E6556` to `#675E50`, amber `#8A5A12` to `#7F530F`, dark sidebar mute
`#8F8470` to `#9D917D`. Everything else is the mockup's value.

**D4. One focus ring.** A 2px terracotta outline with a 2px offset replaces the two-ring glow. It reaches 3:1 on every
surface in both themes (sidebar links use the lighter `--color-marker`).

**D5. Home data.** The shell fetches the first page (up to 100 rows) of `/api/billing/invoices`, `/api/fleet/vehicles`
and `/api/applications?status=IN_REVIEW` for the modules the user may open. No endpoint is added. A failed or forbidden
request drops its widgets. Receivables, overdue, chart, upcoming installments, utilisation and the attention list are
computed from those rows and say so when the page is capped.

**D6. Dropped from the mockup.** "Export" and "New lease application" buttons (no export exists; the application form
lives in Customers), the "since last week" delta (no history), "Billing run closes on 28 February" (no billing-run
date; the note shows days to month end), the sample "1 day overdue / Mercedes in service" rows (real rows replace them),
the keyboard hint on the search box. The search box is real: it opens the customer list filtered by the query.

**D7. Sidebar is the banner.** Brand link, module navigation and the user menu live in the sidebar, which is the
page's `header` landmark (`aria-label="erp-lab"`); the breadcrumb, search, attention link and theme toggle are a bar
above `main`. Accessible names tests rely on (erp-lab, Modules, Breadcrumb, Sign out) are unchanged. Module counts in
the sidebar are `aria-hidden`; the home tiles carry the same numbers in text.

**D8. Sora removed.** `SoraVariable.woff2`, `LICENSE-Sora.txt` and their `SOURCE.md` lines go. Headings use Inter at
weight 650 with -0.035em tracking; numerals are 700 with -0.045em and `tnum lnum`. No new shared dependency.
