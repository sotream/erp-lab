# Tasks

Each task is one Conventional Commit on branch `extract-messaging`, committed by the orchestrator with explicit paths
only. This is a refactor: the `[tester]` task pins guarantees on today's code, so its tests are green when written
(not red), and they must stay green after every later task. Implementers never edit tester files or any existing
test; a test that fails after a move means the move changed behaviour. Every implementation task gets a
`code-reviewer` pass before commit. Agents run `nvm use` and Java 25, never read `.env`, and stop every container
they start. No README or screenshot tasks (owner decision).

## 1. Pin the guarantees

- [x] 1.1 [sonnet][tester] Check every `messaging` scenario against the coverage table in design D8 and add only the
  missing pins, in the existing test classes: in fleet-service, "One row cannot be sent" and "The failed row becomes
  sendable" (three unsent rows on one key, the middle one oversized as in `brokerUnavailable`; assert `sent_at` on the
  first only, then on all three once the middle row is fixed); in fleet-service, "Handling fails for several
  attempts" (block the command's database write for at least 3 s, e.g. a deferred constraint trigger as in
  `rollbackLeavesNoReply`, with a second command on the same key sent behind it; after the block is lifted the first
  is applied exactly once with one reply, and the second is handled only after it), which also pins "Recording rolls
  back with the change"; in fleet-service and contract-service, the malformed tests also assert a log line with the
  topic, partition and offset of each skipped record; in billing-service, `malformedEvent` also asserts the
  partition. Commit
  `test: pin messaging guarantees before the extraction`. Verify: green before and after,
  `scripts/test-affected.sh` (runs fleet, contract and billing tests).

- [x] 1.2 [sonnet] `fix:` the outbox relay marks the confirmed prefix as sent when a later row in the batch fails (the
  pin `confirmedPrefixOnly` found the first row published but never marked, so it is re-sent on every retry). Fix the
  three identical copies the same way, so the 2.1 diff still holds. Verify: fleet, contract and billing tests green

## 2. Shared library

- [x] 2.1 [sonnet] Per design D1 to D3: `build-logic/src/main/kotlin/erp.java-library.gradle.kts`, `erp.java-service`
  built on it, `services/messaging/build.gradle.kts`, and `lab.erp.messaging` with `OutboxWriter`, `OutboxRelay`,
  `ProcessedEvents` and `MessagingConfiguration` (Javadoc lists the required `outbox` and `processed_event` columns),
  the `spring-jdbc` catalog entry, starters as `implementation` (not `api`); `OutboxWriter` rejects nulls (D3).
  No service uses it yet. Add the library to `docs/development.md` (where shared backend code lives, that a library
  applies `erp.java-library`) and to `.claude/rules/backend.md`. Commit `refactor: add shared messaging library`.
  Verify: `scripts/test-affected.sh` (the `build-logic` change runs all backend tests) green, `./gradlew :services:messaging:jar` builds, and before any copy is deleted the relay copies are identical
  apart from package and Javadoc: `f() { grep -vE '^package |^ *(/?\*|\*/)' "$1"; }; m=src/main/java/lab/erp;
  diff <(f services/fleet-service/$m/fleet/messaging/OutboxRelay.java) <(f services/contract-service/$m/contract/messaging/OutboxRelay.java)
  && diff <(f services/fleet-service/$m/fleet/messaging/OutboxRelay.java) <(f services/billing-service/$m/billing/messaging/OutboxRelay.java)`
  prints nothing (true today), and the library's `OutboxRelay` differs from fleet's only in package,
  imports and visibility.

## 3. Switch the services

- [x] 3.1 [sonnet] fleet-service per D4 and D5: depend on the library, `@Import(MessagingConfiguration.class)`, delete
  `OutboxRelay`, the error handler and `@EnableScheduling` from `MessagingConfig`, `Outbox` delegates to
  `OutboxWriter.append` and `reply` builds its map without null entries, `CommandDispatcher` uses
  `ProcessedEvents.markProcessed`. Commit `refactor(fleet): use the shared messaging library`. Verify:
  `scripts/test-affected.sh` green (fleet and the library; the full run is 5.1), no test file changed
  (`git diff --stat HEAD -- services/fleet-service/src/test` is empty).
- [x] 3.2 [haiku] contract-service, same pattern as 3.1: `ReplyEventHandler` uses `ProcessedEvents`; `Outbox` keeps
  `command`, `reserve` and both `event` methods. Commit `refactor(contract): use the shared messaging library`.
  Verify: `scripts/test-affected.sh` green, no test file changed.
- [x] 3.3 [sonnet] billing-service, same pattern: `ContractEventHandler.dedupe` calls `ProcessedEvents` (its two
  `exists` reads stay), remove the "copy of contract-service" and `ponytail:` notes from `MessagingConfig` and
  `Outbox`, keep `@EnableScheduling` on `BillingServiceApplication` with the comment "the billing job needs this
  independent of the library". In `docs/modules/billing.md`,
  replace "a relay (a copy of contract-service's)" and "same columns as contract-service's" with the shared relay
  and table contract. Commit `refactor(billing): use the shared messaging library`. Verify:
  `scripts/test-affected.sh` green, no test file changed.

## 4. Decision record

- [x] 4.1 [sonnet] `docs/adr/0013-shared-messaging-library.md` (Status, Context, Decision, Consequences) from design
  D1 to D6: it carries out the decision of ADR 0008 and 0011 (trigger reached per ADR 0012) without editing them,
  location and build wiring, what the
  library holds, that DDL stays per service, what stays copied and each revisit trigger. In `docs/architecture.md`,
  the outbox rule names the library and the required `outbox` and `processed_event` columns, and the stale layout
  line at `docs/architecture.md:105` ("gateway and fleet-service now") becomes the gateway, one service per module
  and the `messaging` library; the same layout line in `CLAUDE.md`. Accepted ADRs are not edited. Commit
  `docs: record the shared messaging library`. Verify: every relative link in ADR 0013 resolves (`for l in $(grep -oE
  '\]\([^)#:]+' docs/adr/0013-*.md | cut -c3-); do test -e "docs/adr/$l" || echo "broken: $l"; done` prints nothing).

## 5. Checks

- [x] 5.1 [orchestrator] `scripts/test-affected.sh --full`, `scripts/infra.test.sh --app` (images build with the
  library), `npx -y @fission-ai/openspec validate extract-messaging --strict`; `grep -rn "class OutboxRelay"
  services` shows only `services/messaging`. Verify: all green.

## Workflow follow-up

- Code review of the whole branch, PR into `main` (owner merges), then archive the change.
