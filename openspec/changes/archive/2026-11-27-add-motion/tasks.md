# Tasks

Each task is one Conventional Commit on branch `add-motion`, committed by the orchestrator with explicit paths only.
`[tester]` tasks are written from the specs only and must fail (red) when written; implementers never edit them.
Every implementation task gets a `code-reviewer` pass before commit. Agents run `nvm use` first, never read `.env`,
and stop every server they start. Only one agent at a time uses ports 3000/3001.

## 1. List and detail motion

- [x] 1.1 [sonnet][tester] Set `reducedMotion: 'reduce'` as the default in the Fleet and shell Playwright configs, then write Fleet unit and e2e tests for the `fleet-ui` requirements "Motion between the list and the detail", "Navigation without motion" and "Known data shows at once" per design D4 (pairing on both sides inside the shell and standalone, standalone routes unchanged, direct URL, focus, clicks not blocked, reduced motion, no API, seeded detail with disabled actions, cached list page and failed refresh, `useReducedMotion` without `matchMedia`; `clearListCache()` in `test/setup.ts` `afterEach`); verify the new tests fail and existing Fleet and shell tests still pass
- [x] 1.2 [sonnet] Implement design D1 and D2 in the Fleet remote (`motion.ts`, `list-cache.ts`, `viewTransition` links, standalone data router, transition names, seeded detail, cached list page, transition CSS with `pointer-events: none` and reduced-motion guard, Hallmark stamp first); verify Fleet unit via `scripts/test-affected.sh`, `pnpm -C frontend --filter fleet test:e2e`, `pnpm -C frontend --filter shell test:e2e`, lint, typecheck, and sloplint per D4 with 0 FAIL

## 2. Status cue

- [x] 2.1 [sonnet][tester] Write Fleet unit and e2e tests for the `fleet-ui` requirement "A status change is visible" per design D4 (after a successful move, none on load, after a mileage reading, after a failed move or 409 reload, with reduced motion); verify they fail
- [x] 2.2 [sonnet] Implement design D3 (`changedTo`, keyed status span, `inline-block`, scoped keyframes, reduced-motion rule); verify Fleet unit and e2e, lint, typecheck and sloplint 0 FAIL

## 3. Docs

- [x] 3.1 [haiku] Add a short "Motion" note to `docs/modules/fleet.md` (what moves, reduced-motion behavior, the seeded detail and cached list page); verify `pnpm -C frontend screenshots` leaves `docs/screenshots` unchanged

## 4. Integration checks

- [x] 4.1 [orchestrator] Run `scripts/test-affected.sh --full` and `scripts/infra.test.sh --app`; verify all pass and nothing is left running

## Workflow follow-up

- Push `add-motion` and open a PR into `main`. The owner merges.
- After merge, archive with `/openspec-archive-change`.
