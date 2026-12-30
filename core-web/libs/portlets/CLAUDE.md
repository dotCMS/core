# Portlet Development Guide

> **Parent node**: [`core-web/CLAUDE.md`](../../CLAUDE.md) (Angular rules, commands, testing)
> **Reference portlet**: `libs/portlets/dot-tags/` — read the source when in doubt
> **SignalStore docs**: https://ngrx.io/guide/signals/signal-store

## Architecture Pieces

Every CRUD portlet has these parts:

| Piece | What to build | Reference file (`dot-tags`) |
|-------|--------------|----------------------------|
| **Shell** | Minimal wrapper, renders the list component | `dot-tags-shell/dot-tags-shell.component.ts` |
| **List + Store** | Data table with pagination, search, sort; store manages state & HTTP | `dot-tags-list/` and `dot-tags-list/store/` |
| **Create/Edit dialog** | Single component, two modes via `DynamicDialogConfig.data` | `dot-tags-create/dot-tags-create.component.ts` |
| **Routes** | `dotFeatureRoutes` exported from `lib.routes.ts`, registered in `app.routes.ts` | `lib.routes.ts` |

Optional: Import dialog (CSV/file upload) — see `dot-tags-import/`.

## Separation of Concerns (Critical Rule)

| Layer | Responsibility | Owns |
|-------|---------------|------|
| **Store** | Data fetching, state mutations, API calls | HTTP calls, `patchState`, error handling via `DotHttpErrorManagerService` |
| **List Component** | UI orchestration | Opens dialogs, shows confirmations, translates `TableLazyLoadEvent`, debounces search |
| **Create Component** | Form logic | Reactive form, validation, `DynamicDialogRef.close(formValue)` |
| **Shell Component** | Routing wrapper | Just renders the list component |

**Store MUST NOT** open dialogs, inject `DialogService`, or interact with UI. Store is data only.

## Key Rules

- A reaction to one signal is a `signalMethod`, not an `effect`. Inside an `effect` that reads several signals, wrap store method calls in `untracked()` to prevent loops, with a comment saying so (see [STATE_MANAGEMENT → Reacting to one signal](../../../docs/frontend/STATE_MANAGEMENT.md#reacting-to-one-signal-signalmethod-not-effect))
- `take(1)` on one-shot HTTP calls (e.g. `loadById`, dialog saves). **Do NOT add `take(1)` inside `rxMethod`** — `rxMethod` manages subscription lifetime automatically; adding `take(1)` there breaks cancellation
- Error handling: always `catchError` → `httpErrorManager.handle(error)` → `return EMPTY`
- On error from CRUD actions, set status back to `ComponentStatus.LOADED` (not `ComponentStatus.ERROR`) so the list stays usable
- `DotHttpErrorManagerService.handle(error)` for all HTTP errors — no custom error UI
- All user-facing text uses i18n keys via `DotMessagePipe` (`| dm`) or `DotMessageService.get()`
- Key naming: `{feature}.{context}.{element}` (e.g., `tags.confirm.delete.header`)
- `data-testid` (all lowercase) on every interactive element; `[attr.aria-label]` on inputs and icon-only buttons

## Dialog Sizing Standards

| Dialog type | Width |
|-------------|-------|
| Form / add / edit / import | `700px` |
| Confirmation / warning / delete | `500px` |
| Special (iframes, full-screen) | responsive — `min(92vw, 75rem)` or as needed |

Apply `width` on `DialogService.open()` config. For `p-confirmDialog`, set `[style]` on the template element (PrimeNG's `Confirmation` type does not expose `style` as a confirm-call option):

```typescript
// Form dialog (TypeScript)
this.dialogService.open(MyFormComponent, { width: '700px', ... });
```

```html
<!-- Confirmation dialog (template) -->
<p-confirmDialog [draggable]="false" [style]="{ width: '500px' }" />
```

**Exception**: upload/import dialogs also set `contentStyle: { height: '460px' }` to keep a fixed layout while showing inline errors.

## CRUD Patterns

**Modal dialogs (default)**: List component opens `DialogService.open(CreateComponent, ...)`. The dialog closes with the form value; the list component passes it to the store. This is the pattern used in `dot-tags` and should be the default for new portlets.

**Dialogs whose submit can fail into the form (exception)**: when a submit can be rejected in a way that is *a correction to a field the dialog is still holding* — a Lucene or GraphQL query the server parses, say — `close(formValue)` loses the input at the moment the user needs it, and the error surfaces on the screen behind a modal that has already gone. Such a dialog keeps ownership of the submit: it calls the store itself, renders the failure inline, and closes only on success. Keep the request state local to the dialog rather than adding an in-flight flag to portlet state, and clear any unrendered outcome in the dialog's `DestroyRef.onDestroy` — PrimeNG's header X and the Escape key call `DynamicDialogRef.close` directly and never reach your own cancel handler. See `dot-ai`'s `dot-ai-index-create`. `close(formValue)` stays the default for every dialog whose submit cannot fail into the form.

**Routed CRUD (rare)**: Separate route for create/edit pages. Use only when the form is too complex for a dialog (many tabs, nested data). See `dot-experiments` for this pattern.

## When the CRUD Pattern Is Not Enough

Standard CRUD portlets (Shell + List + Store) cover most cases. For portlets with complex domain logic, multiple interconnected features, or large state surfaces, decompose the store into feature slices using `signalStoreFeature()`:

```typescript
export const UVEStore = signalStore(
    withUve(),        // system lifecycle
    withFlags(),      // feature flags
    withPage(),       // page asset domain
    withPageApi(),    // backend interactions
    withWorkflow(),   // workflow/lock
    withEditor(),     // editor UI state
);
```

Each feature slice owns a named prefix in the flat state (e.g. `editor*`, `view*`, `page*`) and exposes only the methods and computeds relevant to its domain. See `libs/portlets/edit-ema/portlet/README.md` for a full example.

## Events-Plugin Pattern (NgRx Signals)

`withState` + store methods stays the default for simple CRUD (`dot-tags`). Reach for the events plugin when:

- Many components dispatch into one store and you do not want to thread method calls through inputs/outputs
- You want an auditable action log (every state change has a named, typed event)
- State transitions and async work should be separated so each can be reasoned about (and tested) on its own

### The pieces

| Piece | Where | Rule |
|-------|-------|------|
| `eventGroup({ source, events: { name: type<Payload>() } })` | `*.events.ts` | One group per source; async flows use `Requested → Succeeded → Failed` triples |
| `withReducer(on(event, ({ payload }, state) => newState))` | store | **Only** place state changes |
| `withEventHandlers` | store | **Only** place for async/HTTP. Handlers **return** their events — `withEventHandlers` dispatches whatever they emit, so no `Dispatcher` here. Use `switchMap` for loads so a re-trigger cancels the in-flight request, and `mergeMap` for per-row actions so acting on one row does not cancel another |
| `injectDispatch(eventGroup)` | component | The store exposes **no methods** for state changes |

### Version note (critical)

The async hook in the installed `@ngrx/signals` (**21.1.1**) is **`withEventHandlers`**. **`withEffects` does not exist** and will not compile — many online examples use that name. Verified exports of `@ngrx/signals/events`:

`event`, `eventGroup`, `on`, `withReducer`, `withEventHandlers`, `injectDispatch`, `Dispatcher`, `Events`, `ReducerEvents`, `mapToScope`, `provideDispatcher`, `toScope`

### Error handling

Same rules as the rest of this guide: the `Failed` handler routes through `DotHttpErrorManagerService.handle(error)` — no custom error UI. A failed LOAD sets `status: ERROR`; a failed CRUD action returns `status` to `LOADED` so the list stays usable. Statuses come from the shared `ComponentStatus` in `@dotcms/dotcms-models` — do not declare a local union.

Split the events by *source*, as the NgRx guide does: what the page asks for, and what the API
answered. The page dispatches only the first group; handlers raise only the second, so the two
halves of an async flow can never be confused. Name page events as commands.

```typescript
// experiments-list-page.events.ts — user intent and lifecycle
export const experimentsListPageEvents = eventGroup({
    source: 'Experiments List Page',
    events: {
        loadExperiments: type<void>()
    }
});

// experiments-api.events.ts — what came back
export const experimentsApiEvents = eventGroup({
    source: 'Experiments API',
    events: {
        listSucceeded: type<DotExperiment[]>(),
        listFailed: type<unknown>()
    }
});

// experiments-list.store.ts
export const ExperimentsListStore = signalStore(
    withState(initialState),
    withReducer(
        // Both groups fold into the one reducer, so reading it tells you who caused each change.
        on(experimentsListPageEvents.loadExperiments, (_event, state) => ({
            ...state,
            status: ComponentStatus.LOADING
        })),
        on(experimentsApiEvents.listSucceeded, ({ payload }, state) => ({
            ...state,
            experiments: payload,
            status: ComponentStatus.LOADED
        })),
        on(experimentsApiEvents.listFailed, (_event, state) => ({
            ...state,
            status: ComponentStatus.ERROR
        }))
    ),
    withEventHandlers(() => {
        const events = inject(Events);
        const service = inject(DotExperimentsService);
        const httpErrorManager = inject(DotHttpErrorManagerService);

        return {
            // Handlers RETURN their events; `withEventHandlers` dispatches whatever they emit, so
            // no `Dispatcher` is injected here. `Dispatcher` is still needed in `withHooks`,
            // where there is no stream to return into.
            loadList$: events.on(experimentsListPageEvents.loadExperiments).pipe(
                switchMap(() =>
                    service.getAll().pipe(
                        mapResponse({
                            next: (experiments) => experimentsApiEvents.listSucceeded(experiments),
                            error: (error: HttpErrorResponse) => {
                                httpErrorManager.handle(error);

                                return experimentsApiEvents.listFailed(error);
                            }
                        })
                    )
                )
            )
        };
    })
);

// component — dispatches page events only; API events are listened to, never dispatched here
readonly #dispatch = injectDispatch(experimentsListPageEvents);
```

### Reference implementations

- `libs/image-editor/src/lib/store/` — feature-sliced: `image-editor.events.ts` + `features/with-*.feature.ts`
- `libs/portlets/dot-experiments/portlet/src/lib/store/` — single-store list example, with the page/API event split below

## Nx Generator Post-Setup

After running the generator:

```bash
pnpm nx generate @nx/angular:library --name=portlet \
  --directory=libs/portlets/dot-{feature} \
  --tags=type:feature,scope:dotcms-ui,portlet:{feature} \
  --prefix=dot --standalone --no-interactive
```

**Required fixes**:

1. **tsconfig alias** in `core-web/tsconfig.base.json`: change generated `"portlet"` → `"@dotcms/portlets/dot-{feature}/portlet"`
2. **project.json** `name`: change to `portlets-dot-{feature}-portlet`
3. **Unit tests are Vitest with Spectator, not Jest.** Delete any generated `jest.config.ts` and
   copy `vite.config.mts` from `libs/portlets/dot-network/`, replacing `dot-network` with
   `dot-{feature}` (the cache directory, the test `name` `portlets-dot-{feature}-portlet`, the
   JUnit output file and the coverage directory). `tools/generate-vite-configs.mjs` only converts
   projects that still have a Jest config, so it skips a new library. Copy `src/test-setup.ts`
   from the same library.
4. **tsconfig.spec.json**: add `isolatedModules: true` in `compilerOptions` (required for transitive deps)
5. **tsconfig.spec.json**: keep minimal — only `module`, `target`, `types` (`vitest/globals` among them) — and include
   `src/**/*.ts`, as `dot-network` does
6. **Delete** generated `README.md` and boilerplate component in `src/lib/portlet/`
7. **The `test` target is inferred** by the `@nx/vitest` plugin in `core-web/nx.json` from
   `vite.config.mts`; there is no include list to edit. Confirm with
   `pnpm nx test portlets-dot-{feature}-portlet -- --passWithNoTests` (Vitest exits 1 when a
   project has no spec files yet).
8. **Revert the generator's incidental reformatting.** `@nx/angular:library` rewrites
   `nx.json`, `tsconfig.base.json` and `.vscode/extensions.json` from 4-space to 2-space
   indentation. Only the tsconfig alias is a real change — restore the other files and add the
   alias by hand, or the diff buries the feature under hundreds of formatting lines.

## Making the portlet reachable

A row in `cms_layouts_portlets` is **not** enough. `MenuHelper.getMenuItems()` resolves every
layout portlet id through `PortletAPI` and silently skips ids it cannot find, so an undeclared
portlet never reaches the menu, `MenuGuardService` rejects the route, and the app redirects to the
first portlet instead. The symptom is a route that "does not exist" with nothing in the console.

1. Declare it in `dotCMS/src/main/webapp/WEB-INF/portlet.xml`.
2. **Pin the new portlet by id in `SerializationHelperTest.testFromXmlFile`** — optional but
   worth it. The test asserts **containment only**; an exact count was deliberately rejected
   (see the comment at the top of `testFromXmlFile`), so there is **no count to bump**. Adding
   a portlet does not turn it red. If you want the migration protected against a silent revert,
   add an exactness block asserting the portlet's class, as the `categories` entries do —
   containment alone still passes if someone swaps the class back.
3. The portlet id must equal the **whole first URL segment** of the route: `MenuGuardService`
   matches that segment against `/api/v1/menu`.

Declaring is not registering. Without an UpgradeTask or a starter change the portlet stays
invisible to customers until someone adds it to a layout by hand, which is usually what you want
while the screens are still landing.

`portlet.xml` is a webapp resource, so testing this needs a rebuilt image.

## Before you push

CI runs `nx affected -t lint`, `nx affected -t test` and `nx format:check` against `origin/main` —
**every affected project, not just yours**. Linting one project locally is what lets an import-order
error in an app or a sibling lib reach CI. Run what CI runs:

```bash
npx nx affected -t lint --base=origin/main --exclude=tag:skip:lint
npx nx affected -t test --base=origin/main
npx nx format:check --base=origin/main
```

Backend suites run only in a full PR run, so a portlet.xml change can look green in a partial run
and fail later on `SerializationHelperTest`.

## Anti-Patterns

| Do NOT | Do Instead |
|--------|-----------|
| Store opens dialogs or injects DialogService | Component opens dialogs, passes result to store |
| An `effect` that reacts to one signal, or calls store methods with no `untracked()` | A `signalMethod`; or `untracked()` with a comment in an effect that reads several signals |
| Adding `"strict": true` to tsconfig.json | Omit — causes issues with Angular compiler |
| Omitting `isolatedModules: true` from tsconfig.spec.json `compilerOptions` | Add it — transitive deps fail without it |
| Hardcoded text in templates | Use `DotMessagePipe` (`| dm`) for all user-facing text |
| Custom error dialogs | Use `DotHttpErrorManagerService.handle(error)` everywhere |
| `@Input()` / `@Output()` decorators | Use `input()` / `output()` signal functions |
| `*ngIf` / `*ngFor` structural directives | Use `@if` / `@for` control flow |

## Other Reference Portlets

- **`dot-tags`** — Canonical reference for the standard CRUD pattern (modal dialogs, SignalStore)
- **`dot-experiments`** — Full CRUD with guards, resolvers, shell, routed create/edit
- **`dot-analytics`** — Enterprise license checking, lazy loading
- **`dot-content-drive`** — Complex nested routing, reference for test config
- **`edit-ema/portlet`** — Reference for complex portlets: feature slice decomposition, flat prefixed state, and a screen split into regions. `EditEmaEditorComponent` is layout only: it places the regions, decides which show in edit and preview mode, and injects only `UVEStore`. The toolbar, palette, browser toolbar, canvas, SEO results, edit panel and content editor each read and write `UVEStore` directly, with no inputs or outputs between them and the editor, and ask for a content editor by dispatching a `uveContentEditorEvents` request that only the content editor listens to. What each region owns, the store state it uses and the requests it sends: [`edit-ema/ARCHITECTURE.md` → Where to find things](edit-ema/ARCHITECTURE.md#where-to-find-things)
- **`uve/portlet`** — The page editor that changes the layout on the page itself. It started as a copy of `edit-ema/portlet` and replaces it once `FEATURE_FLAG_UVE_CANVAS` (off by default) is on for everyone: `app.routes.ts` loads one or the other. Until then, a fix that both editors need goes in both libs. They share `edit-ema/ui` and the images in `edit-ema/portlet`
- **`dot-locales`** — Legacy pattern only (uses `ComponentStore`). Do not use as a model for new work
