---
paths:
  - "docs/**"
  - "README.md"
---

# Docs rules

- English, active voice, short. Show how the system works instead of listing files.
- Diagrams: Mermaid for architecture, saga sequences, state machines and ER. Hand-made SVG only for the key
  README diagrams (`docs/images/`).
- Screenshots come from `pnpm -C frontend screenshots` with seed data. Never add a hand-made screenshot.
- Every command in the docs must run as written. Check it before committing.
- ADRs: `docs/adr/NNNN-kebab-title.md` with Status, Context, Decision, Consequences. Do not edit an accepted ADR.
  Supersede it with a new one.
- Docs must match `openspec/specs/`. If they disagree, the spec wins. Fix the doc or raise it.
