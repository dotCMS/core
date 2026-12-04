# UI contract: `dot-edit-content-sidebar-workflow-selector`

Presentational; no store injection. Rendered in the sidebar Actions tab, below the lock section, for the states
`assign`, `assign-denied`, `select`, `no-actions`. It is also rendered in state `select`, with `selectedSchemeId`
set, above the action buttons in the `ok` state when the store's `canSwitchWorkflow` is true, so the author can
switch the current scheme (AC-010, test id `sidebar-workflow-switch`).

## Inputs
| Input | Type | Notes |
|---|---|---|
| `state` | `'assign' \| 'assign-denied' \| 'select' \| 'no-actions'` | required |
| `contentTypeName` | `string` | `{0}` in the assign message |
| `assignOptions` | `DotCMSWorkflow[]` | multiselect options, shown as given |
| `assignOptionsLoading` | `boolean` | multiselect `loading` |
| `assigning` | `boolean` | Assign button `loading` + disabled, and the multiselect disabled, so the pick can't change mid-save (both are also disabled in `assign-denied`) |
| `selectOptions` | `SelectItem[]` | `{ value: schemeId, label: name }` |
| `canAccessWorkflowSchemes` | `boolean \| null` | link only when `true` |
| `selectedSchemeId` | `string \| null` | the current scheme when switching; with a value the select shows it and the notice is left out |
| `assignRejected` | `boolean` | the server refused the assign (403); the `assign-denied` notice is then soft red (`severity="error"`, role alert) instead of the yellow warning |
| `disabled` | `boolean` | the scheme select is disabled; the sidebar sets it on the switch above the actions while an action saves, the lock changes or the actions reload, as the action buttons are |

## Outputs
| Output | Payload | When |
|---|---|---|
| `assign` | `string[]` scheme ids | Assign clicked with a non-empty selection; no confirmation |
| `schemeSelected` | `string` scheme id | A scheme is chosen in the single select (once per change). Not named `select`: that native DOM event bubbles from text selection inside the host. |
| `assignOptionsRequested` | none | Every time the assign multiselect opens, so options that failed to load are asked for again; the store ignores it while they are loading or loaded. |

## Rendering per state (test ids)
- Notice `sidebar-workflow-selector-notice` (yellow `dot-edit-content-sidebar-notice`) with the state's message;
  left out when `selectedSchemeId` is set.
- Controls have no visible label (developer decision); each is named for screen readers with `ariaLabel`
  (`edit.content.sidebar.workflow.assign.label` / `.select.label`).
- `assign`: `.form .field` with `p-multiSelect` `sidebar-workflow-assign-select` (enabled) + button
  `sidebar-workflow-assign-button` (disabled until a selection exists).
- `assign-denied` (no content-type write permission up front, or a 403): denied message; multiselect and
  `sidebar-workflow-assign-button` both disabled. Any pick is cleared when the state changes, so a refused pick
  does not stay in the disabled multiselect. The notice is yellow up front, soft red after a 403.
- `select`: `p-select` `sidebar-workflow-select`, showing `selectedSchemeId` when set, empty otherwise.
- `no-actions`: message; link `sidebar-workflow-schemes-link` to `/dotAdmin/#/c/workflow-schemes` only when
  `canAccessWorkflowSchemes`, otherwise the "contact your admin" message.
