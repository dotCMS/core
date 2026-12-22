# dotCMS Core Constitution

<!--
  This constitution is loaded by every /speckit-* skill and is the supreme source
  of project law for spec-driven work in dotCMS/core. It intentionally mirrors the
  "Critical Rules" and "Progressive Enhancement" guidance in the repository root
  CLAUDE.md and the /docs standards. When CLAUDE.md and this file disagree, update
  both — they must stay in sync.
-->

## Core Principles

### I. Legacy-Aware Development (NON-NEGOTIABLE)

dotCMS/core is a mixed-age codebase and must be treated as one, not as greenfield.

- Modern domain code lives under `com.dotcms.*`; ~15+ yr old but **still-active** legacy
  lives under `com.dotmarketing.*`. New code SHOULD prefer modern `com.dotcms.*` packages
  and patterns.
- When touching legacy code, apply **progressive enhancement** (add generics, `@Override`,
  `@Nullable`, replace `System.out` with `Logger`, `*ngIf` → `@if`, etc.) — improve
  incrementally; do **not** rewrite legacy subsystems wholesale as a side effect of a
  feature or fix.
- Respect the patterns already present in the module being edited. New code must read like
  the code around it (naming, comment density, service access via `APILocator`).
- Every plan MUST state its **Legacy Impact**: does it touch `com.dotmarketing.*`? What are
  the backward-compatibility and migration implications?

### II. Configuration & Logging Discipline (NON-NEGOTIABLE)

- Use `Config.getStringProperty(...)` / `Logger.info(this, ...)` only. **Never** `System.out`,
  `System.getProperty`, or `System.getenv`.
- Dependency versions go in `bom/application/pom.xml` **only** — never in `dotCMS/pom.xml`.
- Core modules compile to Java 25 by default; runtime is Java 25.

### III. Security by Default (NON-NEGOTIABLE)

- No hardcoded secrets. Validate all input. Never log sensitive data.
- Follow [Security Principles](../../docs/core/SECURITY_PRINCIPLES.md).

### IV. Contract Correctness

- REST endpoints: `@Schema` MUST match the actual return type. `openapi.yaml` is
  auto-generated — description changes go in Java `@Operation`/`@Parameter` annotations and
  the regenerated yaml is committed alongside the Java change.
- Be mindful of rollback-unsafe changes (DB schema, ES mapping, API contracts) — see
  [Rollback-Unsafe Change Categories](../../docs/core/ROLLBACK_UNSAFE_CATEGORIES.md).

### V. Test-First / TDD (NON-NEGOTIABLE)

Test-Driven Development is mandatory. **No implementation code shall be written before:**

1. **Tests are written** whenever possible — using the layer-appropriate type(s): unit,
   Postman, integration, and/or e2e. Each behavior is tested at the **lowest layer that can
   prove it**. E2E is the layer of last resort: it is added only for a user journey that meets
   a condition in the [e2e criteria](../../core-web/apps/dotcms-ui-e2e/README.md#when-to-write-unit-vs-integration-vs-e2e),
   and leaving it out because a lower layer already proves the behavior is not the exception
   described in item 2.
2. **Tests are validated and approved by the developer.** If a test type genuinely cannot be
   implemented, the developer must **explicitly say so and explain why** — silence is not
   consent, and "no tests" is never the default.
3. **Tests are confirmed to FAIL** for the right reason (the **Red** phase) before any
   implementation is written.

Only after these three gates pass may implementation proceed (Green), followed by refactor.
`/speckit-tasks` MUST order every user story as tests → approval gate → Red gate →
implementation, and `/speckit-implement` MUST honor that order and halt at each gate.

Operational notes:

- Prefer running targeted tests — specific classes/methods
  (`-Dit.test=Class#method`), Postman via `-Dpostman.collections=`. Broader (or full)
  suite runs are acceptable when the change is large enough to warrant them — just be
  aware the full integration suite takes 60+ minutes.
- Prefer reusing existing utilities (`UtilMethods`, `APILocator`, batch
  `permissionAPI.filterCollection`) over new bespoke helpers, in both tests and code.

## Architecture Decision Records (ADRs)

ADRs are binding architectural context and live **only** in the private repository
`dotCMS/platform-adrs` (catalogued in its `INDEX.md`, stored under `decisions/`).

- **ADR consultation is mandatory in the plan phase.** Before an implementation plan is
  finalized, relevant existing ADRs MUST be consulted (via the `/speckit-adr-context` skill /
  `.specify/scripts/bash/adr-context.sh`) and treated as binding input. A plan that conflicts
  with an **accepted** ADR must resolve or explicitly justify the conflict.
- **Spec-Kit MUST NOT create, edit, or commit ADRs — anywhere.** ADRs are authored only in
  `dotCMS/platform-adrs` through its own process (`new-adr.sh` + `template.md`). Any
  `/speckit-*` skill may **propose** an ADR (title + rationale, recorded under "Proposed
  ADRs" in the plan), but must never write an ADR file in this repo or that one.

## Reporting to the Developer

Naming a reference is never the problem. The problem is **gatekeeping the meaning on it** — making
the reader open a file, a commit, a task list or an ADR to find out what the sentence meant.

The test applies to the sentence, not to the kind of token in it: **could the reader act on this
without opening the thing it names?**

- Every finding, status line and summary MUST say what the thing is or does, in ordinary words,
  and then attach the pointer in parentheses: "proving that choosing ten files uploads ten files
  is still pending (T065)", not "T065 is pending".
- This holds whatever the pointer is. A spec or task identifier, a commit sha, a CI run id and an
  ADR number are all unreadable on their own, so none of them may stand in for the meaning:
  "reverted the row-targeting change, which stopped rows accepting a drag (016fb679f0)", not
  "reverted in 016fb679f0"; "ADR-0018 makes the database authoritative for folder and host, so the
  scope belongs in the SQL builder", not "per ADR-0018".
- **References are encouraged.** File paths, class and method names, config keys, field names and
  line numbers are specific and directly checkable, and a sha earns its place once the sentence
  has said what changed. The repair for a bare reference is always to add the meaning beside it,
  never to delete the reference.
- If a list of pending items reads as a column of codes, rewrite it.

Why it matters: there are hundreds of identifiers across `spec.md` and `tasks.md` and no developer
holds them in their head, and a sha or run id cannot be read at all without going to fetch it.

This governs in-session output, not the spec artifacts: `spec.md` and `tasks.md` keep their IDs, and
the convergence findings table keeps its `Source` column. What changes is the prose around them.

## Governance

- This constitution supersedes ad-hoc practices for spec-driven work. All specs, plans, and
  tasks are validated against it; the plan phase enforces the Constitution Check and the ADR
  gate.
- Complexity that violates a principle must be justified in the plan's Complexity Tracking
  table, or the plan is rejected.
- Amendments: keep this file and root `CLAUDE.md` in sync; bump the version below.

**Version**: 1.2.1 | **Ratified**: 2026-07-03 | **Last Amended**: 2026-12-18

<!-- 1.1.0: Principle V strengthened to Test-First / TDD (NON-NEGOTIABLE) with the 3-gate rule. -->
<!-- 1.2.0: Added "Reporting to the Developer" — never let a reference carry the meaning. Say what
     a thing is or does, then attach the pointer. Applies to spec/task IDs, commit shas, run ids
     and ADR numbers alike; references themselves stay encouraged. -->
<!-- 1.2.1: Principle V clarified — test each behavior at the lowest layer that can prove it; e2e
     only for a journey that meets the e2e criteria, and leaving it out otherwise is not an
     exception that needs justifying. -->

