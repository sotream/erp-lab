# ui-select Specification

## Purpose

The shared select control that replaces native selects in the shell and the remotes.

## Requirements

### Requirement: One shared select

Every single-choice dropdown SHALL be the shared `Select` from `@erp/ui`; no native `<select>` SHALL be rendered by
the shell or a remote. It SHALL be a `combobox` named by its visible label, open a `listbox` of `option`s, and keep
its value in `value` / `onValueChange`, with `""` meaning no choice. It SHALL work in a modal dialog, support
disabled, placeholder and error (`aria-invalid`) states, and add no inline `<style>` element.

#### Scenario: Filter by status

- **WHEN** the user opens the Status filter and picks "Overdue"
- **THEN** the combobox shows "Overdue" and the list is requested with `status=OVERDUE`

#### Scenario: Option for no choice

- **WHEN** the user picks "All" after picking another status
- **THEN** the value is `""` and the request carries no status

#### Scenario: Inside a dialog

- **WHEN** the swap dialog is open and the user opens the replacement vehicle select
- **THEN** the list is visible above the dialog and picking an option closes only the list

#### Scenario: Strict CSP

- **WHEN** any select is opened under `style-src 'self'`
- **THEN** no CSP violation is reported

### Requirement: Select look

The trigger SHALL have the height, radius and border of the text controls, a chevron icon at least 0.875rem from the
right edge, and text that never runs under the icon (long text is ellipsised in a toolbar and wraps in a form or dialog). Colours SHALL come from theme tokens,
and disabled text SHALL keep 5:1 contrast without `opacity`.

#### Scenario: Chevron spacing

- **WHEN** a select shows a long option label
- **THEN** the label is cut with an ellipsis (toolbar) or wraps (form, dialog) before the icon and the icon has inner padding in both themes
