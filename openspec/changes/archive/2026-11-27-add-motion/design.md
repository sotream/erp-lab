# Design

## Context

Fleet is a Module Federation remote. Inside the shell it renders under the shell's data router
(`createBrowserRouter` + `RouterProvider` from `react-router/dom`); standalone, `bootstrap.tsx` uses
`BrowserRouter`. `react-router` (8.5.3) is a shared singleton, so the remote's `Link`s use the shell's router, and
`Link` supports `viewTransition`. Today `DetailView` renders "Loading vehicle…" until `getVehicle` resolves, and
`List` mounts with skeleton rows until `listVehicles` resolves. The Dusk tokens define `--dur-short` (220ms),
`--dur-long` (420ms) and `--ease-out`; `base.css` shortens animations under reduced motion but does not reach
`::view-transition-*`. Screenshot capture runs with `reducedMotion: 'reduce'`. Unit tests use `MemoryRouter`
(not a data router) and jsdom has no `matchMedia` and no View Transitions.

## Goals / Non-Goals

**Goals:** a real row-to-card morph both ways, one status change cue, no new dependency. The seeded detail and the
cached list page are one code path, with or without motion.

**Non-Goals:** shell motion, register form motion, list reveals, an animation library, other modules.

## Decisions

### D1. View transitions through React Router

- The list's vehicle link and "Back to list" get `viewTransition` when motion is allowed. React Router wraps the
  navigation in `document.startViewTransition` (with `flushSync`) and skips it where the API is missing.
  Alternatives: calling `startViewTransition` by hand (fights the router's render), an animation library (new
  dependency, JS layout animation).
- `useReducedMotion()` in `frontend/remotes/fleet/src/motion.ts`: `useSyncExternalStore` over `matchMedia('(prefers-reduced-motion: reduce)')`,
  returning `false` when `window.matchMedia` is undefined (jsdom), so existing unit tests keep working. Reduced
  motion therefore starts no transition at all. `fleet.css` also sets `animation: none` on
  `::view-transition-group(*)`, `-old(*)`, `-new(*)` under the media query as a guard for a mid-session toggle.
- Standalone `bootstrap.tsx` moves to `createBrowserRouter` + `RouterProvider` from `react-router/dom` (as the
  shell). Routes stay the same as route objects (`/fleet/*` and the `Navigate` fallback); `AuthProvider` stays
  outside `RouterProvider`.

### D2. A real morph

- Pairing: each list row gets `view-transition-name: vehicle-<id>` (inline style); the detail card (`.fleet-panel`
  of the detail, present in every state of the detail page that has vehicle data) gets the same name. All rows are
  named, not only the clicked one: ids are unique, and twenty layers are cheap.
  ponytail: name only the clicked row (`useViewTransitionState`) if snapshot cost ever shows.
- Open: the row link passes its vehicle in `Link` `state`. `DetailView` seeds from `location.state` when the id
  matches, renders the card at once, and still fetches `getVehicle` and replaces the data (the seed may be stale;
  writes use the fetched version, so actions stay disabled until the fetch resolves). A direct URL has no seed and
  shows "Loading vehicle…" as today; no morph, no error.
- Back: `frontend/remotes/fleet/src/list-cache.ts` exports `listCache` (a `Map` from `status|page` to the last
  result) and `clearListCache()`. `List` renders the cached result at once on mount, then refetches and replaces it;
  a failed refetch shows the usual error view with retry, as on a first load. So the row exists when the
  transition captures the new state. Unit tests call `clearListCache()` in `test/setup.ts` `afterEach` so tests stay
  order-independent.
  ponytail: unbounded in-memory cache per session, a few pages at most; add a size cap if pages multiply.
- Timing: `::view-transition-group(*)` uses `--dur-long` and `--ease-out`. The browser animates the group's size
  and transform; that is the browser's animation, not ours, and our CSS animates no layout property.
- Input: `::view-transition { pointer-events: none; }` so the overlay never swallows clicks during the 420ms.
- Focus: unchanged. React Router does not move focus and the activated link unmounts, so focus falls to the body,
  as today; a test checks `document.activeElement === document.body` after Enter on open and on back.
- Clipping: `.fleet-table-wrap` has `overflow-x: auto` and `backdrop-filter`; named rows are captured as their own
  snapshot layers outside the wrapper, so they are not clipped. Manual check while implementing; no test.

### D3. Status change cue

- `DetailView` keeps `changedTo: Status | null`. Only the status-move path sets it, and only when the response's
  status differs from the previous one. Any load, reload (including after 409), failure or mileage reading clears it.
- The status value in `Fields` renders as `<span className="fleet-status" data-status=...>`; when `changedTo` equals
  the shown status the span gets `data-changed` and `key={changedTo}`, so it mounts once and runs `fleet-status-in`:
  opacity 0 to 1 and `scale(0.92)` to `scale(1)` over `--dur-short` with `--ease-out`.
- `.fleet-status` gets `display: inline-block` so `scale()` applies. The keyframe rule targets
  `.fleet-detail .fleet-status[data-changed]` only, so list badges never animate.
- Under reduced motion `fleet.css` sets `animation: none` on that selector, so no animation exists to observe.

### D4. Tests

- Playwright default for existing tests: `reducedMotion: 'reduce'` in the Fleet and shell `playwright.config.ts`
  `use`, so existing e2e do not run through transitions. New motion tests opt in with
  `page.emulateMedia({ reducedMotion: 'no-preference' })`.
- E2E (Chromium): an init script wraps `document.startViewTransition` (calling through) and records calls plus the
  `view-transition-name`s present in the old and new DOM; tests assert the call on open and back, that
  `vehicle-<id>` exists on both sides, none with reduced motion, inside the shell (3000) and standalone (3001).
  Standalone routes (`/fleet/new`, unknown path) still behave as before. For the status cue, an `animationstart`
  listener installed before the click records `fleet-status-in` on the element found by role and text; none on
  load, after a mileage reading, after a failed move, or with reduced motion. Focus after keyboard navigation is
  the body. A click on the new page right after the transition starts reaches its target.
- Unit (Vitest): seeded detail renders the card with actions disabled before the fetch resolves, then the fetched
  data with actions enabled; a direct URL without state still works; the list renders a cached page on remount and
  the error view when the refetch fails; `useReducedMotion` without `matchMedia`
  returns false and with a mocked `matchMedia` follows it; `data-changed` appears only after a successful status
  move to a new status. Transition starts are e2e only.
- `HALLMARK_PUPPETEER=<scratchpad>/pptr node ~/.claude/skills/hallmark/scripts/sloplint.mjs frontend/remotes/fleet/src/fleet.css --scope app`
  reports 0 FAIL.

## Risks / Trade-offs

- [Stale seed shown briefly] The fetch replaces it; writes wait for the fetched version.
- [Browsers without the API] Firefox and older Safari skip transitions; behavior unchanged.
- [Screenshots] Capture uses reduced motion and fixtures; images stay the same, checked by task 2.1.
