# dotCMS UI E2E Tests

Browser end-to-end tests for the dotCMS admin UI. This is the **canonical** E2E suite — Playwright, Nx, and **pnpm**.

## Prerequisites

- Docker and a docker compose setup you already use locally
- dotCMS license at `~/.dotcms/license/license.dat`
- Node.js per [`.nvmrc`](../../../.nvmrc) (`nvm use`)
- Java per [`.sdkmanrc`](../../../.sdkmanrc) (`sdk env install`)
- [`just`](../../../justfile) from the repo root
- Dependencies installed in `core-web/` (`pnpm install`)

## Local debug flow (frontend developers)

Use this path when iterating on a feature and debugging tests interactively.

### 1. Build a local dotCMS image

From the **repo root**:

```bash
just build-no-cache
```

This performs a full rebuild (clears Nx/Angular/node_modules caches) and produces the local test image:

```text
dotcms/dotcms-test:1.0.0-SNAPSHOT
```

### 2. Point your docker compose at that image

In your habitual docker compose file, set the dotCMS service image:

```yaml
image: dotcms/dotcms-test:1.0.0-SNAPSHOT
```

Start your stack and wait until dotCMS is reachable at `http://localhost:8080/dotAdmin`.

### 3. Run Playwright in UI mode (Angular on :4200)

From **`core-web/`**:

```bash
pnpm nx e2e dotcms-ui-e2e --ui
```

This runs in **dev** mode (`CURRENT_ENV=dev`):

- Starts the Angular dev server on port **4200** (proxies `/api/*` to `:8080`)
- Opens Playwright's interactive UI for step-by-step debugging

Ensure dotCMS is already running on **8080** before starting. Playwright reuses an existing dev server when one is already up (`E2E_REUSE_EXISTING_SERVER` defaults to `true`).

### 4. Run and debug tests manually

Use the Playwright UI to pick specs, run individual tests, inspect traces, and iterate on locators.

**Codegen** (record selectors against the running app):

```bash
npx playwright codegen http://localhost:4200/dotAdmin
```

### Quick reference

All steps in order:

```bash
# 1. repo root — build local dotCMS image
just build-no-cache

# 2. your compose file — set image: dotcms/dotcms-test:1.0.0-SNAPSHOT, then start the stack
docker compose up

# 3. core-web/ — Angular dev server on :4200 (optional; Playwright can start this for you in step 4)
pnpm nx serve dotcms-ui

# 4. core-web/ — Playwright UI against :4200 (proxies API to :8080)
pnpm nx e2e dotcms-ui-e2e --ui
```

Ensure dotCMS is up on **8080** before step 4. If step 3 is already running, Playwright reuses it (`E2E_REUSE_EXISTING_SERVER=true` by default).

### Useful dev variants

All commands run from `core-web/`:

```bash
# Full lifecycle: builds Docker image, starts dotCMS via Maven, opens Playwright UI
pnpm e2e:dev

# Headless dev run against an already-running stack (faster feedback)
pnpm e2e:dev:headless

# Filter by test name
pnpm nx e2e dotcms-ui-e2e --grep "Login"

# Run a specific file
pnpm nx e2e dotcms-ui-e2e src/tests/login/login.spec.ts

# Different reporter
pnpm nx e2e dotcms-ui-e2e --reporter=list
```

> **Note:** `pnpm e2e:dev` runs the `e2e:dev:full` target — a heavy, end-to-end path that builds the dotCMS Docker image, runs `docker:stop` / `docker:start` via Maven, waits for `:8080`, then launches Playwright **UI mode** (`--ui`). Use it when you want Maven to manage the full stack. When dotCMS is already running (see [Local debug flow](#local-debug-flow-frontend-developers)), prefer `pnpm e2e:ui` or `pnpm nx e2e dotcms-ui-e2e --configuration=dev` instead.

## Full suite / CI parity from local

To run the **entire** E2E suite the same way CI does (headless, full Maven lifecycle):

From the **repo root**:

```bash
just test-e2e
```

Equivalent:

```bash
./mvnw -pl :dotcms-ui-e2e verify \
  -De2e.test.skip=false \
  -De2e.test.env=ci \
  -Dmaven.build.cache.skipCache=true
```

This:

- Provisions dependencies and Playwright via Maven
- Runs tests with `CURRENT_ENV=ci` (base URL `http://localhost:8080`, no Angular dev server)
- Executes headless against dotCMS directly

Secondary path from `core-web/` (also builds Docker and manages containers via Nx):

```bash
pnpm e2e:ci
```

Prefer `just test-e2e` when validating before merge — it matches the CI pipeline (full suite locally; CI runs **3 parallel shards** — see [CI sharding](#ci-sharding)).

### CI sharding

PR CI runs the Playwright suite as **three parallel jobs** (Playwright `--shard=1/3`, `2/3`, `3/3`; GitHub job names use “1 of 3” to keep artifact names valid — artifact names reject `/`). Each job boots its own dotCMS stack from the prebuilt Docker artifact. Suites are defined in `.github/test-matrix.yml`; `pom.xml` passes `e2e.playwright.args` through to Nx (no spaces in the Maven property — CI tokenizes on spaces).

**Why 3 shards?** A single job with workers still exceeded the ~25m E2E phase target. Three parallel jobs each run ~⅓ of the suite; phase wall-clock is `max(shard durations)`, not the sum. Sharding is orthogonal to Playwright `workers` in `playwright.config.ts`.

Run one shard locally (Maven lifecycle, same as CI):

```bash
./mvnw -pl :dotcms-ui-e2e verify \
  -De2e.test.skip=false \
  -De2e.test.env=ci \
  -De2e.playwright.args=--shard=1/3
```

With the stack already up:

```bash
cd core-web && CI=true CURRENT_ENV=ci pnpm exec nx run dotcms-ui-e2e:e2e --configuration=ci -- --shard=1/3
```

#### How to add a 4th shard

1. Choose new total `M` (e.g. 4). Update **every** existing suite’s `--shard=N/M` so `N` runs 1…M with the same `M`.
2. In `.github/test-matrix.yml`, duplicate an e2e suite entry; set `name` / `stage_name` to **4 of 4** (no `/`) and `maven_args` to include `-De2e.playwright.args=--shard=4/4` (plus `-De2e.test.env=ci -pl :dotcms-ui-e2e`).
3. Update the shard examples in this README to use `/4`.
4. Validate on a PR: four green jobs, disjoint coverage, acceptable runner cost.

No workflow JavaScript changes are required if args continue to flow through Maven properties.

## Environment reference

| Mode | `CURRENT_ENV` | Base URL | Backend |
|------|---------------|----------|---------|
| Dev (default) | `dev` | `http://localhost:4200` | Angular proxy → `:8080` |
| CI | `ci` | `http://localhost:8080` | Direct dotCMS |

### Environment variables

| Variable | Values | Default | Purpose |
|----------|--------|---------|---------|
| `CURRENT_ENV` | `dev` \| `ci` | `dev` | Selects base URL and webServer behavior |
| `HEADLESS` | `true` \| `false` | `true` in CI | Override browser visibility |
| `E2E_BASE_URL` | URL | per env | Override base URL |
| `E2E_REUSE_EXISTING_SERVER` | `true` \| `false` | `true` | Reuse running Angular dev server |

### Reports and artifacts

| Artifact | Location |
|----------|----------|
| HTML report | `apps/dotcms-ui-e2e/playwright-report/` |
| JUnit | `apps/dotcms-ui-e2e/test-results/junit.xml` |
| Nx output | `dist/.playwright/apps/dotcms-ui-e2e/` |
| Screenshots / video / traces | `apps/dotcms-ui-e2e/test-results/` (on failure / retry) |

Open a report manually:

```bash
npx playwright show-report apps/dotcms-ui-e2e/playwright-report
```

In dev mode, the HTML report opens automatically when tests finish.

## When to write Unit vs Integration vs E2E

**Governing rule:** put each assertion at the **lowest level that can prove it**. E2E is the level of last resort.

**Default: no new E2E.** Every spec drives a real browser against the full stack, and adds to a phase that already needs [three parallel CI jobs](#ci-sharding) to stay near its time target, and to the suite's flake surface. Most changes are fully proven by the cheaper levels below, and leaving E2E out in that case needs no justification.

This section holds the criteria for deciding whether a feature or fix needs an E2E. Apply it **when choosing test types** — including a Spec-Kit plan's Test Strategy — not after a Playwright spec has already been written.

| Level | What is real | What is mocked | Use for |
|-------|--------------|----------------|---------|
| **Unit** | One component or class | All collaborators (services, store, HTTP, child components) | Pipes, guards, form validation, mapping logic, component output with stubbed deps (Vitest + Spectator) |
| **Integration (FE)** | Angular app: real services, store, router, child components, PrimeNG | **Only HTTP** (`HttpTestingController`) | Request/response wiring, navigation, your bindings into PrimeNG — assert *your* contract, not PrimeNG internals |
| **E2E (browser)** | Full deployed stack (UI → backend → DB/ES) | Only third-party SaaS at the network edge | Cross-subsystem propagation a mock cannot fake: publish → index → delivery, real workflow transitions, server-side auth enforcement, E2E-class production incidents |

### 1. Use a cheaper test when one fits

| What you need to prove | Write |
|------------------------|-------|
| Logic in one component, pipe, store or service — form validation, error messages, show/hide rules, copy | **Unit** (Vitest + Spectator) |
| Services, store, router and PrimeNG working together, with only HTTP mocked | **Integration (FE)** (`HttpTestingController`) |
| Java business logic — APIs, factories, database, cache, permission checks, workflow actionlets, jobs, reindex | **Java integration test** (`dotcms-integration`) |
| What an endpoint accepts and returns — status codes, fields added, renamed or removed, error responses | **Postman** (`dotcms-postman`), asserting the fields, not only the status |
| One field type or one widget on its own | **Unit or Integration (FE)** |
| Layout or styling | **Unit**, or manual QA |

### 2. An E2E is a candidate only when at least one of these holds

- **Only the full stack shows it.** The behavior exists only when browser, backend and database or index run together: publish → index → render, a real workflow transition, a permission the server enforces for a limited user.
- **It crosses a UI boundary no single test covers.** Angular ↔ legacy Dojo/JSP screens, the Block Editor inside Dojo, UVE ↔ Edit Content.
- **A shared component changed.** A component or service used by several screens (for example, workflow action buttons used by both Edit Content and UVE): cover the journey of each consumer that depends on the change. Find consumers with `pnpm nx graph` or by searching for the import.
- **A contract the UI calls changed and no spec covers the flow.** A `*Resource.java` endpoint or a Struts/Dojo action changed, and no spec under `src/tests/` exercises the screen that calls it. Postman proves the response; the E2E proves the screen still works.
- **It reproduces a regression a customer reported, or one that returned after a fix.** Name the issue in the PR.

If none holds, do not add an E2E. That is the expected outcome for most changes.

### 3. Before writing it, all of these hold

- It tests a **user journey** — a role, the steps, and the result the user sees (for example, *create a contentlet with categories as a user who lacks permission on some of them*) — not a single assertion.
- No spec under `src/tests/` already covers the journey. If one does, extend it.
- It follows the [data strategy](#data-strategy-e2e) and [API setup](#api-setup-srcrequests) rules below.
- The PR description names, in one line, the journey and the step 2 condition it meets.

### Backend-only changes

Most backend PRs need no E2E. Business logic, factories, jobs, schedulers and threads that do not change an endpoint or action are covered by Java integration tests. If an E2E was the first test to catch a database or business-logic bug, the missing test is an integration test: add it there.

### Do not write E2E for

Send these back in review:

- Field validation, form error messages, copy, or visual layout → **Unit or Integration**
- One spec per field type, or per combination of options → **Unit or Integration**, plus at most one journey
- A single endpoint's request/response shape → **Integration or Postman**
- Deterministic logic in one service → **Unit**
- Setup done by clicking through the UI → **REST helpers in `src/requests/`**
- Coverage or "being thorough" with no user journey → **Delete / refuse in review**

### Data strategy (E2E)

- Tests run against an **empty starter** — a clean dotCMS instance with no pre-existing content.
- Baseline seed data (sites, users) may exist but is **read-only** — do not mutate shared seed records.
- Any data a test asserts on must be **created by that test**, namespaced (e.g. `e2e_<journey>_<uuid>_`), and **cleaned up** on success and failure.

```typescript
test('Edit blog post', async ({ page, request }) => {
    const blog = await createContent(request, {
        contentType: 'Blog',
        title: `e2e_blog_${Date.now()}`,
        body: 'Test content'
    });

    await page.goto(`/content/edit/${blog.identifier}`);
    // ... assertions ...

    await deleteContent(request, blog.identifier);
});
```

Prefer `beforeEach` / `afterEach` or fixtures for setup and teardown. See existing patterns in `src/fixtures/` and `src/requests/`.

### API setup (`src/requests/`)

**All test data must be created via the REST API** — never through the UI during setup. The `src/requests/` folder holds shared helpers that call dotCMS endpoints directly (Playwright `APIRequestContext`).

Current modules include: `contentType.ts`, `contentlets.ts`, `sites.ts`, `folders.ts`, `pages.ts`, `templates.ts`, `schemas.ts`, `workflow.ts`, `workflowActions.ts`, `field-variables.ts`, `updateFeatureFlag.ts`.

**Before adding a new helper:**

1. Search `src/requests/` for an existing function that already covers the endpoint or payload you need.
2. **Reuse** it if it fits — do not duplicate API calls in specs or fixtures.
3. If nothing exists, add a function to the **most relevant file** in `src/requests/` (one concern per file, shared across specs).
4. Wire complex multi-step setup in `src/fixtures/`, but keep raw HTTP calls in `src/requests/`.

Never inline `request.post(...)` in a spec when the same call belongs in `src/requests/`.

## Creating new E2E tests

1. **Check the level first** — walk [When to write Unit vs Integration vs E2E](#when-to-write-unit-vs-integration-vs-e2e); if a cheaper test can prove it, do not add E2E.
2. **Copy an existing spec** under `src/tests/` that matches your feature area (e.g. `edit-content/fields/relationship-field/`).
3. **Follow the project layout** — see [AGENTS.md](AGENTS.md) for file naming, locators, and gotchas.
4. **Use Page Object Model** — shared UI in `src/pages/`, field-specific helpers in `tests/.../helpers/`, API setup in `src/requests/` and `src/fixtures/`.
5. **Locator priority:** `getByRole` → `getByTestId` → `getByLabel` → CSS (Dojo iframe only).
6. **Create your own data via REST API** — use helpers in `src/requests/`; check for duplicates before adding a new endpoint wrapper (see [API setup](#api-setup-srcrequests) above).

## AI-assisted workflow

Recommended pipeline when adding E2E coverage for a feature or issue:

1. **Write the cheaper tests first** — component logic, form validation and HTTP wiring in Vitest + Spectator; business logic in Java integration tests; endpoint shapes in Postman. Most behavior should already be proven at this level.
2. **Decide whether an E2E is needed** — walk [When to write Unit vs Integration vs E2E](#when-to-write-unit-vs-integration-vs-e2e). If none of its "candidate" conditions holds, stop here.
3. **`/e2e-flow`** — clarifies the journeys with you, writes a BDD spec, then implements and runs the Playwright tests in this project. It does **not** decide whether an E2E is needed; the previous step does. It ships in the `dotcms-workflows` plugin of the private [dotCMS/dotcms-claude-plugins](https://github.com/dotCMS/dotcms-claude-plugins) repository: `/plugin marketplace add dotCMS/dotcms-claude-plugins`, then `/plugin install dotcms-workflows@dotcms-claude-plugins`.
4. **Re-evaluate with AI** — before merging, ask which proposed E2Es are redundant because Unit, Integration or Postman tests already cover the same behavior. Drop or push those assertions down per the criteria above.

The repo's `dot-test-plan` skill is not part of this pipeline: it writes the manual QA plan for a pull request after it merges.

The skills own the detailed process; this README is the entry point and the redundancy gate.

## Project layout

```
src/
  fixtures/     # auth, API setup (e.g. relationship.fixture.ts)
  pages/        # shared page objects (*.page.ts)
  utils/        # iframe, portlets, credentials
  requests/     # REST API helpers for test data (content types, contentlets, sites, …)
  tests/        # specs grouped by feature
playwright.config.ts
```

Code conventions, Angular/Dojo gotchas, and locator rules: **[AGENTS.md](AGENTS.md)**.
