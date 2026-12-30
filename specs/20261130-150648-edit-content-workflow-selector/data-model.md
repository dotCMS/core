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
| `canEditContentTypes` | `boolean \| null` | `null` | `STRUCTURES` write permission of the user (general, not per type); null until asked, asked once when a type with no scheme is shown; a failed check stores `true` |

Removed: computed `showSelectWorkflowWarning`. Renamed: computed `workflowSchemeOptions` → `workflowSelectOptions`.

New computed `canSwitchWorkflow` (AC-010): a current scheme, 2+ parsed schemes, `initialContentletState` is `new`,
`copy` or `reset`, no `getResetWorkflowAction()`, not `isReadOnly()`, not `isViewingHistoricalVersion()`. When true,
the `ok` state shows the scheme select above the action buttons.

## Remembered scheme (outside the store, AC-011)

`localStorage['dotcms.edit-content.workflow-schemes']` (`WORKFLOW_SCHEME_STORAGE_KEY`) holds
`{ [contentTypeId]: schemeId }`, per browser. Written by `setSelectedWorkflow` and by Assign when it picks one of 2+.
Read through `parseWorkflowsWithDefault(data, preferredSchemeId)`: the only scheme wins, else the remembered one if
the type still has it, else none. Applied on new content, translation copies, reset content (no workflow status
scheme; its `firstStep` becomes `currentStep`) and the post-assign reload. Content already in a step keeps its
status scheme. Unreadable or unavailable storage counts as nothing remembered.

## Derived: `workflowSelectionState`

`'loading' | 'ok' | 'none' | 'assign-denied' | 'assign' | 'select' | 'no-actions'`, first match wins:

| # | State | Condition |
|---|---|---|
| 1 | loading | `state() === LOADING`, or `!isPermissionsSettled()` (existing content, `canLock() === null`) |
| 2 | ok | `currentSchemeId` set and `currentContentActions[currentSchemeId]` non-empty |
| 3 | none | `isReadOnly()` or `isViewingHistoricalVersion()` or no `contentType()` |
| 4 | loading | computed `awaitsContentTypeWritePermission`: editor and lock permission loaded, `contentType().workflows` empty, not read-only or historical, `canEditContentTypes === null` |
| 5 | assign-denied | `contentType().workflows` empty, and `canEditContentTypes === false` or (`workflowAssign.denied` and `workflowAssign.contentTypeId === contentType().id`) |
| 6 | assign | `contentType().workflows` empty |
| 7 | select | no `currentSchemeId`, `Object.keys(schemes()).length >= 2` |
| 8 | no-actions | otherwise |

## Transitions

- `loading` (`awaitsContentTypeWritePermission`) → (effect) `canEditContentTypes` asked once, with the editor's
  `currentUser` (fetched only if not there yet) → `assign`, or `assign-denied` when
  false (no options request, no save).
- `assign` → (effect) options LOADING → LOADED/ERROR (once per type); from ERROR, opening the multiselect loads
  them again.
- `assign` → Assign → `status: SAVING` → success: `contentType.workflows` = selected, schemes/actions reloaded →
  `ok` (one scheme with actions, auto-selected; or 2+ usable: the first assigned one in the options' list order is
  selected and remembered, with the switch select) or `no-actions` (none usable).
- `assign` → Assign → PUT succeeds, actions reload fails → `contentType.workflows` = selected, success toast, error
  handled → `no-actions` (the type has schemes; no action is known).
- `assign` → Assign → 403 → `assign-denied` (sticky for that type id); computed `isWorkflowAssignRejected` is true,
  so the notice is soft red (an up-front denial stays yellow).
- `assign` → Assign → other error → stays `assign`, error toast.
- Assign in flight → the editor moves to another content type (the dialog reuses the store) → the late result only
  sets `status: IDLE`; it doesn't change the new type, and a late 403 doesn't deny it.
- The options load ignores a repeat call while LOADING or LOADED for the same type (checked before `switchMap`), so
  opening the multiselect during the automatic load doesn't cancel it.
- The assign PUT leaves out `systemActionMappings` (GET returns objects; the save reads action ids), so the backend
  keeps the type's mappings.
- `select` → choose → `setSelectedWorkflow(id)` (remembered for the type) → `ok` or `no-actions`.
- `ok` with `canSwitchWorkflow` → choose another scheme → `setSelectedWorkflow(id)` → actions and step follow it.
- `no-actions` → (effect) portlet access loaded once.
