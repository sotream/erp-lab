---
paths:
  - "openspec/**"
---

# OpenSpec rules

- Specs describe observable behavior with `#### Scenario:` blocks (WHEN/THEN). No class names or library choices.
  Those go in `design.md`.
- Cover the domain edge cases: overdue payments, cancel halfway through a saga, duplicate events, mileage exactly
  at the limit, rounding of money.
- `tasks.md`: one task per commit. Each task names its model (`[haiku]`, `[sonnet]`, `[sonnet][tester]`,
  `[orchestrator]`) and how to verify it. Each task group lands its own tests and docs.
- Haiku gets only tasks with a ready pattern and no decisions. Anything with a choice, calculation, concurrency,
  transactions or security goes to Sonnet.
- Run `openspec validate <change> --strict` after every edit.
- Do not edit `openspec/specs/` by hand. It changes only through archive.
