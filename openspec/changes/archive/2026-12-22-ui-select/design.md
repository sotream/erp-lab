## Context

Six native selects, each styled per remote (`.x-control`). Native chevron placement cannot be fixed reliably across
browsers, and the open list is OS-drawn.

## Decisions

- **Base UI over native styling.** The owner asked for a custom dropdown. `appearance: none` with a background
  chevron was tried first and works, but the open list stays native.
- **Base UI over Radix.** Radix Select calls `react-remove-scroll`, which injects an inline `<style>` on open. The
  CSP is `style-src 'self'`; the csp-guard Playwright fixture fails on it, and the CSS holds scrollbar widths, so a
  hash allowlist is not stable. Base UI offers `CSPProvider disableStyleElements`.
- **Shared dependency.** `@base-ui/react` is a dependency of `@erp/ui` only. `@erp/ui` is already an MF singleton,
  so there is one copy of Base UI at runtime; no new entry in the `shared` config.
- **Empty value.** The API keeps `""` for "no choice". An option may carry `""` ("All"); without one, `placeholder`
  shows. Base UI receives `null` for "nothing selected".
- **Name and label.** The visible `<label htmlFor>` names the combobox button. The label no longer wraps the control,
  so the accessible name is just "Status".
- **Dialog autofocus.** `Dialog` focuses the first `[role=combobox]`, not `select`.

## Risks

- Tests need jsdom polyfills (`installSelectPolyfills`) and a pointer sequence; both live in `@erp/ui/testing`.
