# Data model: workflow selector state

## Store state additions (`EditContentState`)

| Field | Type | Initial | Meaning |
|---|---|---|---|
| `workflowAssign.contentTypeId` | `string \| null` | `null` | Content type the options and the denied flag belong to |
| `workflowAssign.options` | `DotCMSWorkflow[]` | `[]` | Non-archived schemes offered in `assign` (`schemescontenttypes.schemes`, as-is) |
| `workflowAssign.optionsStatus` | `ComponentStatus` | `INIT` | INIT → LOADING → LOADED / ERROR |
| `workflowAssign.status` | `ComponentStatus` | `IDLE` | IDLE ↔ SAVING while the assign request chain runs |
| `workflowAssign.denied` | `boolean` | `false` | The last assign for `contentTypeId` returned 403 |
| `canAccessWorkflowSchemes` | `boolean \| null` | `null` | Access to the `workflow-schemes` portlet; null until asked |

Removed: computed `showSelectWorkflowWarning`. Renamed: computed `workflowSchemeOptions` → `workflowSelectOptions`.

## Derived: `workflowSelectionState`

`'loading' | 'ok' | 'none' | 'assign-denied' | 'assign' | 'select' | 'no-actions'`, first match wins:

| # | State | Condition |
|---|---|---|
| 1 | loading | `state() === LOADING`, or `!isPermissionsSettled()` (existing content, `canLock() === null`) |
| 2 | ok | `currentSchemeId` set and `currentContentActions[currentSchemeId]` non-empty |
| 3 | none | `isReadOnly()` or `isViewingHistoricalVersion()` or no `contentType()` |
| 4 | assign-denied | `contentType().workflows` empty, `workflowAssign.denied`, `workflowAssign.contentTypeId === contentType().id` |
| 5 | assign | `contentType().workflows` empty |
| 6 | select | no `currentSchemeId`, `Object.keys(schemes()).length >= 2` |
| 7 | no-actions | otherwise |

## Transitions

- `assign` → (effect) options LOADING → LOADED/ERROR (once per type).
- `assign` → Assign → `status: SAVING` → success: `contentType.workflows` = selected, schemes/actions reloaded →
  `ok` (one scheme with actions, auto-selected), `select` (2+ usable) or `no-actions` (none usable).
- `assign` → Assign → PUT succeeds, actions reload fails → `contentType.workflows` = selected, success toast, error
  handled → `no-actions` (the type has schemes; no action is known).
- `assign` → Assign → 403 → `assign-denied` (sticky for that type id).
- `assign` → Assign → other error → stays `assign`, error toast.
- `select` → choose → `setSelectedWorkflow(id)` → `ok` or `no-actions`.
- `no-actions` → (effect) portlet access loaded once.
