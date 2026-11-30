# UI contract: `dot-edit-content-sidebar-workflow-selector`

Presentational; no store injection. Rendered in the sidebar Actions tab, below the lock section, for the states
`assign`, `assign-denied`, `select`, `no-actions`.

## Inputs
| Input | Type | Notes |
|---|---|---|
| `state` | `'assign' \| 'assign-denied' \| 'select' \| 'no-actions'` | required |
| `contentTypeName` | `string` | `{0}` in the assign message |
| `assignOptions` | `DotCMSWorkflow[]` | multiselect options, shown as given |
| `assignOptionsLoading` | `boolean` | multiselect `loading` |
| `assigning` | `boolean` | Assign button `loading` + disabled |
| `selectOptions` | `SelectItem[]` | `{ value: schemeId, label: name }` |
| `canAccessWorkflowSchemes` | `boolean \| null` | link only when `true` |

## Outputs
| Output | Payload | When |
|---|---|---|
| `assign` | `string[]` scheme ids | Assign clicked with a non-empty selection; no confirmation |
| `schemeSelected` | `string` scheme id | A scheme is chosen in the single select (once per change). Not named `select`: that native DOM event bubbles from text selection inside the host. |

## Rendering per state (test ids)
- Notice `sidebar-workflow-selector-notice` (yellow `dot-edit-content-sidebar-notice`) with the state's message.
- `assign`: `.form .field` with label + `p-multiSelect` `sidebar-workflow-assign-select` (enabled) + button
  `sidebar-workflow-assign-button` (disabled until a selection exists).
- `assign-denied`: denied message; multiselect disabled; no button.
- `select`: label + `p-select` `sidebar-workflow-select`.
- `no-actions`: message; link `sidebar-workflow-schemes-link` to `/dotAdmin/#/c/workflow-schemes` only when
  `canAccessWorkflowSchemes`, otherwise the "contact your admin" message.
