# Store Naming (NgRx Signal Store)

How to name what a Signal Store exposes: state keys, computeds, methods, updaters and types. These rules apply to new code and to the store members you touch. Don't rename an untouched store just to apply them. How to build a store is covered in [STATE_MANAGEMENT.md](./STATE_MANAGEMENT.md).

**The test for any name:** a reader who sees `store.<name>()` in a template, with no other context, can tell what it holds and what type it has.

## Quick rules

| # | Rule | Wrong | Right |
|---|------|-------|-------|
| 1 | Use the backend/API term for a domain concept, one term per concept | `schemaId`, `workflowId` (for a scheme) | `schemeId` |
| 2 | No `current`, `last`, `get`, `temp` or `new` prefixes, unless the store holds the counterpart they contrast with | `currentStep`, `lastTask`, `getActions` | `workflowStep`, `workflowTask`, `schemeActions` |
| 3 | In a store with several domains, prefix root keys with the domain that owns them; never leave a generic word bare at the root | `step`, `task`, `status`, `options` | `workflowStep`, `lockStatus`, `schemeAssign.options` |
| 4 | Booleans start with `is`, `has`, `can` or `should` (`show*` only for template visibility), including nested fields and component inputs | `denied`, `assigning`, `loading` | `isDenied`, `isAssigning`, `isLoading` |
| 5 | Request progress is a `<request>Status: ComponentStatus` key in state, plus derived `is<Verb>ing` computeds, never a stored boolean | `isLoadingActions: boolean` in state | `actionsStatus` + `isLoadingActions` computed |
| 6 | What a UI area shows is a string-union `*Status` computed. `State` is reserved for the store and its slices | `workflowSelectionState` | `workflowAreaStatus: WorkflowAreaStatus` |
| 7 | Collections are plural; a `Record` keyed by id is named `<Value>By<Key>` | `currentContentActions: Record<id, Action[]>` | `actionsByScheme` |
| 8 | Name state by what it holds, not by the event that wrote it | `workflowActionSuccess: DotCMSContentlet` | `savedContentlet` |
| 9 | Methods start with a verb that says what they do, not what triggered them | `onSchemeChange`, `setSelectedWorkflow` | `selectScheme` |
| 10 | Don't add a computed that only re-reads one state key | `getCurrentStep = computed(() => store.step())` | read `store.workflowStep()` |

## State keys

- **Nouns for what the key holds.** Use a singular noun for one value (`contentlet`), a plural for a list (`locales`) and `<Value>By<Key>` for a map (`actionsByScheme`, `schemesById`).
- **Selections.** Use the bare id (`schemeId`) when the store holds one selection of that kind. Use `selected*` only to tell it apart from another id of the same type.
- **Unknown vs false.** A permission or flag the backend has not answered yet is `boolean | null`, with `null` meaning "not asked yet". Say so in the JSDoc on the key (`canLock`, `canEditContentTypes`).
- **Nested slices.** Inside a slice the domain is already given, so short names are fine (`schemeAssign.options`). Name each request status in the slice after its request (`optionsStatus`, `saveStatus`), never a bare `status` next to another status.

## Request status

| Holds | Key | Derived computed |
|-------|-----|------------------|
| Progress only | `<request>Status: ComponentStatus` | `isLoading<X>`, `isSaving`, `is<Verb>ing` |
| Progress + an error message the UI reads | `<request>Status: RequestState` (`{ status, error }`) | same |

- Use one status per request, named after the request: `lockStatus`, `localesStatus`, `versionsStatus`.
- Don't keep `isLoading: boolean` next to a status in state: the two drift apart. Derive the boolean from the status.

## UI status unions

When a template switches on "what this area shows", model it as a string union and expose it as a computed:

```typescript
/** What the workflow area of the sidebar shows. First match wins: … */
export type WorkflowAreaStatus = 'loading' | 'ok' | 'none' | 'assign' | 'select' | 'no-actions';

workflowAreaStatus: computed<WorkflowAreaStatus>(() => { /* … */ })
```

- Use kebab-case literals.
- Document the order of the cases in the JSDoc on the type.
- Don't expose one boolean per case (`isWorkflowAssignRejected`, `awaitsX`). The template compares against the union instead.

## Computeds

- **Name the value, not the work.** A signal is already a getter, so `get*`, `compute*` and `calc*` add nothing.
- **Booleans follow rule 4:** `is*` (state), `has*` (contains), `can*` (permission or ability), `show*` (template visibility only).
- **Scope a computed to what it reads.** It holds the selected scheme's actions, so the name is `schemeActions`, not `actions`.

## Methods

| Verb | Use for | Example |
|------|---------|---------|
| `load*` | Fetch from the backend (usually `rxMethod`) | `loadActions`, `loadSchemeAssignOptions` |
| `select*` | The user picks one item from a list held in state | `selectScheme` |
| `set*` | Replace a value with no side effects | `setActiveTab` |
| `update*` | Merge a partial change into an existing value | `updateDraft` |
| `toggle*` | Flip a boolean | `toggleSidebar` |
| `clear*` / `reset*` | Back to empty / back to the initial value | `clearSavedContentlet` |
| Domain verb | A backend command | `fireWorkflowAction`, `assignSchemesToContentType`, `lockContent` |

- Don't use `on*` for store methods. `on*` names a component's event handler. The store method says what happens (`onLocaleChange` would be `switchLocale`).
- Name the `clear*` / `reset*` method after the key it clears (`savedContentlet` → `clearSavedContentlet`).

## Updaters, helpers and types

- **Standalone updaters** return `Partial<State>`. Use `set<Thing>()` (`setPending()`) for a fixed change. Use `to<Slice>(apiData)` to map backend data to a slice (`toWorkflowSlice`).
- **Private helpers inside `withMethods`:** verb + target (`patchSchemeAssign`, `showAssignedToast`).
- **Types:** `<Store>State` for the store, `<Slice>State` for a nested slice (`SchemeAssignState`), `<Value>By<Key>` for a record (`SchemesById`, `ActionsByScheme`), `<Area>Status` for a UI union. Avoid vague words such as `Parsed*`, `*Data` or `*Info`.
- **Shared models** in `libs/dotcms-models` mirror the backend. Leave them as they are; rename on the store side only.

## Component inputs fed from the store

- An input that receives a store value takes the store's name when the meaning is the same: `[schemeOptions]="$store.schemeOptions()"`, `[schemeId]="$store.schemeId()"`.
- Boolean inputs follow rule 4: `[isAssigning]`, `[isLoadingAssignOptions]`.

## Renaming checklist

Renaming store members is easy to get subtly wrong. For each rename:

1. **Rename only.** Put renames in their own commit, without logic changes, so review is a diff of names.
2. **Find every use:** store, features, model types, components, templates (`.html`), specs and mocks. Check other libs too (`grep -rw <name> core-web/libs core-web/apps`).
3. **Replace whole words only** (`\b…\b`) and use the case-sensitive form: `workflowAssign` must not match `isLoadingWorkflowAssignOptions` or `WorkflowAssignState`.
4. **Rename generic words by hand.** Don't run a global replace on `status`, `step`, `task`, `options` or `denied`. They also appear in API types (`status.step`) and other interfaces (`RequestState.status`).
5. **Run `tsc` and compare it with the baseline.** Vitest does not type-check, so a wrong rename can pass every test. Run `pnpm exec tsc -p libs/<lib>/tsconfig.lib.json --noEmit` and the same with `tsconfig.spec.json`, on HEAD and on your change, and compare. Then build or serve the app: TypeScript does not check templates.
6. **Update the names in comments and JSDoc,** plus the test descriptions that quote the old name.
