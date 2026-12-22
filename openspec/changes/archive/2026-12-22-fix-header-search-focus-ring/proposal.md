## Why

The header search field removes its outline on keyboard focus and only tints a 1px border, so the keyboard audit
"Register a customer with the keyboard" fails.

## What Changes

- The header search field shows the shared focus ring.

## Capabilities

### New Capabilities

### Modified Capabilities

- `ui-theme`: the focus ring requirement names the header search field.

## Impact

`frontend/shell/src/shell.css`. No API or data change.
