# Feature Specification: Workflow REST API — read and edit an action's roles and sub-actions

**Feature Branch**: `38870-workflow-action-editor-rest`

**Created**: 2026-12-08

**Status**: Draft

**Type**: Task

**Input**: GitHub issue dotCMS/core#38870 — "Workflow REST API: read and edit an action's roles and
sub-actions", and the onboarding brief `38870.md` (plan locked 2026-12-08).

## Context

The Angular Workflow Schemes screen will replace the legacy JSP screen, and it can only call REST.
REST already covers schemes, steps, actions, firing and system-action mappings. It does not cover the
**action editor**: who can use an action, and the sub-actions the action runs.

A **sub-action** is one actionlet attached to an action (for example "Send Email"), with its own
saved settings and its position in the run order. A **setting definition** describes what settings an
actionlet type has.

All changes add to the API. No existing field or endpoint is renamed or removed.

| Endpoint (`/api/v1/workflow/…`) | Change |
|---|---|
| `GET /actions/{actionId}` | Adds `whoCanUse` (role IDs) |
| Every response that returns an action | `hasOnlyBatchActionlet` returns the real value |
| `GET /actions/{actionId}/actionlets` | Adds each sub-action's saved `parameters` |
| `GET /actionlets` (and the `actionlet` inside each sub-action) | Each setting definition adds `type`: `"text"`, `"checkbox"` or `"dropdown"`. Dropdowns keep their options in the existing `multiValues` |
| `PUT /actionlets/{actionletId}` | **New.** Body `{"parameters": {key: value}}`. Updates one sub-action's settings; keeps its ID and position. Returns the updated sub-action |
| `PUT /actions/{actionId}/actionlets/_reorder` | **New.** Body `{"actionletIds": [...]}`: every sub-action ID of the action once, in the new order. Returns the new list |

Both new endpoints return sub-actions in the same shape as `GET /actions/{actionId}/actionlets`.

The reorder takes the whole list in one request, so the new order is saved at once or not at all. The
existing reorders in this resource move one item per call and cannot do that. The shape follows
`PUT /v1/layouts/_reorder`.

### Security per endpoint

Access levels:

- **Logged-in user**: any authenticated user, front-end or backend. No user → 401.
- **Backend user**: a logged-in user with backend access. Anyone else → 401.
- **Workflow Schemes access**: an enterprise license, and roles that give access to the Workflow
  Schemes portlet. Without it → 403.

| Endpoint | Who can call it | Needs Workflow Schemes access | Fields only for users with Workflow Schemes access | Errors |
|---|---|---|---|---|
| `GET /api/v1/workflow/actions/{actionId}` | Logged-in user | No | `whoCanUse` | 401 · 403 · 404 unknown action |
| `GET /api/v1/workflow/actions/{actionId}/actionlets` | Logged-in user | No | each sub-action's `parameters` | 401 · 403 · 404 unknown action |
| `GET /api/v1/workflow/actionlets` | Logged-in user | No | — | 401 |
| `PUT /api/v1/workflow/actionlets/{actionletId}` (new) | Backend user | Yes | — | 401 · 403 · 404 unknown sub-action · 400 bad body or invalid value · 500 save failed |
| `PUT /api/v1/workflow/actions/{actionId}/actionlets/_reorder` (new) | Backend user | Yes | — | 401 · 403 · 404 unknown action · 400 bad body or bad list |
| `POST /api/v1/workflow/actions/{actionId}/actionlets` (add a sub-action) | Logged-in user | Yes | — | 401 · 403 · 404 unknown action or actionlet type · 400 bad body or invalid value |
| `DELETE /api/v1/workflow/actionlets/{actionletId}` | Logged-in user | Yes | — | 401 · 403 · 404 unknown sub-action |
| `POST /api/v1/workflow/actions` | Logged-in user | Yes | — | 401 · 403 · 400 missing `whoCanUse` |
| `PUT /api/v1/workflow/actions/{actionId}` | Logged-in user | Yes | — | 401 · 403 · 404 unknown action · 400 missing `whoCanUse` |
| `POST /api/v1/workflow/actions/separator` | Logged-in user | Yes | — | 401 · 403 |
| `GET /api/v1/workflow/contentlet/{inode}/actions` | Logged-in user who can read the content | No | — | 401 · 403 no read permission · 404 unknown content |
| `POST /api/v1/page/actions` | Backend user | No | — | 401 |
| `POST /api/v1/workflow/schemes/import` | Logged-in user | Yes | — | 401 · 403 · 500 when a sub-action's settings cannot be saved |
| `POST /api/v1/workflow/schemes/{schemeId}/copy` | Logged-in user | Yes | — | 401 · 403 · 500 when a sub-action's settings cannot be saved |

Rules:

- A field limited to users with Workflow Schemes access is left out of the response (the key is
  absent) for everyone else.
- `whoCanUse` is returned only by `GET /actions/{actionId}`.
- Reading an action outside the System Workflow needs an enterprise license; without one the two
  action GETs return 403.
- `GET /contentlet/{inode}/actions` lists only the actions the user is allowed to use.
- On the two new endpoints the 403 comes before any 404 or any check against stored data, so IDs
  cannot be probed.
- Every endpoint that returns an action returns the real `hasOnlyBatchActionlet`.

## User Scenarios & Testing *(mandatory)*

### User Story 1 — Edit an action without losing its roles (Priority: P1)

A workflow administrator opens an action in the Angular editor. The editor loads the roles that can
use the action, shows them, and sends them back on save. Saving an action replaces its roles with the
ones sent, so an editor that cannot read them would erase them on every save.

**Why this priority**: Without it, every save from the new screen silently removes access to the
action. It is the one gap that causes data loss.

**Independent Test**: Give an action two roles, read it, save it back unchanged, read it again. The
roles are the same.

**Acceptance Scenarios**:

1. **Given** an action whose who-can-use list has roles A and B, **When** an administrator reads the
   action, **Then** the response includes `whoCanUse` with the IDs of A and B.
2. **Given** that response, **When** the administrator saves the action with the same `whoCanUse`,
   **Then** the action still has exactly roles A and B.
3. **Given** a save request (create or update) without `whoCanUse`, **When** it is sent, **Then** the
   response is 400 and nothing is saved.
4. **Given** a save request with `whoCanUse: []`, **When** it is sent, **Then** the action has no
   roles.
5. **Given** an action with a batch-only sub-action, **When** it is read, **Then**
   `hasOnlyBatchActionlet` is `true`. Without one, it is `false`.

---

### User Story 2 — See and edit a sub-action's settings (Priority: P1)

The administrator opens a sub-action (for example "Send Email") and sees its saved settings, each
drawn as the right control: a text field, a checkbox or a dropdown with its options. They change the
settings and save. The sub-action keeps its ID and its place in the run order.

**Why this priority**: Without it the new editor cannot show or change any sub-action's settings,
which is most of what the action editor does.

**Independent Test**: Add a sub-action, read the action's sub-actions, update one setting, read again.
The new value is there, and the ID and position did not change.

**Acceptance Scenarios**:

1. **Given** an action with sub-actions, **When** an administrator reads them, **Then** each one
   includes its saved settings, and the list is in run order.
2. **Given** a setting that was never saved, **When** the sub-actions are read, **Then** that setting
   shows its default value.
3. **Given** the list of actionlet types (or the actionlet inside a sub-action), **When** it is read,
   **Then** each setting definition has `type` set to `"text"`, `"checkbox"` or `"dropdown"`, and
   dropdowns list their options in `multiValues`.
4. **Given** a sub-action, **When** its settings are updated, **Then** the new values are saved, and
   its ID and position are unchanged. The response is the updated sub-action.
5. **Given** an update that leaves a setting out, sends it as `null` or sends it empty, **When** it is
   sent, **Then** that setting is cleared: saved as blank, read back as `null`. (A setting never saved
   reads back as its default, per scenario 2.)
6. **Given** a setting that only accepts emails or user IDs, **When** an update sends an invalid value
   for it, **Then** the response is 400 and nothing is saved.
7. **Given** an unknown sub-action ID, **When** an update is sent, **Then** the response is 404.
8. **Given** the settings cannot be written to the database, **When** an update is sent, **Then** the
   response is 500 and the saved settings are unchanged.

---

### User Story 3 — Reorder sub-actions (Priority: P2)

Sub-actions run in order, and the first one that stops processing ends the run. The administrator
drags sub-actions into a new order and saves it in one request.

**Why this priority**: Order changes what the action does, but an action still works in its current
order, so it ranks after not losing data.

**Independent Test**: Reorder an action's sub-actions, read them back, fire the action. The list and
the run follow the new order.

**Acceptance Scenarios**:

1. **Given** an action with sub-actions X, Y, Z, **When** the reorder is sent with Z, X, Y, **Then**
   the response lists Z, X, Y, and reading the sub-actions again gives the same order.
2. **Given** that new order, **When** the action is fired, **Then** the sub-actions run as Z, X, Y.
3. **Given** a reorder list that misses one of the action's sub-actions, contains an unknown ID or an
   ID of another action's sub-action, or repeats an ID, **When** it is sent, **Then** the response is
   400 and the order is unchanged.

---

### User Story 4 — Only workflow administrators see or change this data (Priority: P1)

Sub-action settings can hold sensitive values (for example email recipients or keys), and roles say
who may run an action. Content editors still read actions to run them.

**Why this priority**: New read data and new writes must not widen who sees or changes workflow
configuration.

**Independent Test**: Repeat stories 1–3 as a backend user without Workflow Schemes access.

**Acceptance Scenarios**:

1. **Given** a backend user without Workflow Schemes access, **When** they call either new write
   endpoint, **Then** the response is 403 and nothing changes. This holds even when nothing would be
   written: a sub-action whose type has no settings, or an empty reorder. The 403 comes before any 404
   or any check against stored data, so IDs cannot be probed.
2. **Given** that user, **When** they read an action or its sub-actions, **Then** the response is
   returned as today, with the `whoCanUse` and sub-action `parameters` keys absent.
3. **Given** a request with no logged-in user, or a logged-in user who is not a backend user, **When**
   it calls a new endpoint, **Then** the response is 401.

---

### Edge Cases

- An action with no sub-actions: reading returns an empty list; for a workflow administrator, reordering
  with an empty list succeeds and changes nothing.
- A reorder sent for an unknown action ID: 404.
- A rejected reorder must not change the order that later reads or runs see.
- A failed settings update must not change the saved settings.
- An action with no roles: an administrator gets `whoCanUse: []`; a user without access gets no
  `whoCanUse` key.
- Roles saved by the legacy screen are returned as role IDs too, the same as roles saved through REST.
- A Multiple Approver sub-action saved with an empty approvers list: the update succeeds and the
  setting reads back as `null`.

## Requirements *(mandatory)*

### Functional Requirements

**Roles and batch flag**

- **FR-001**: `GET /actions/{actionId}` MUST return `whoCanUse`: the IDs of the roles that can use the
  action, in the same format the action save accepts. No other endpoint adds `whoCanUse`.
- **FR-002**: Every response that returns an action MUST return `hasOnlyBatchActionlet: true` when the
  action has at least one batch-only sub-action, and `false` otherwise.
- **FR-003**: Saving an action (create and update) without `whoCanUse` MUST return 400 and save
  nothing. An empty list MUST remove all roles.

**Sub-action settings**

- **FR-004**: `GET /actions/{actionId}/actionlets` MUST return each sub-action's saved settings, in
  run order. A setting never saved MUST show its default value.
- **FR-005**: Each setting definition (in `GET /actionlets` and in the `actionlet` inside each
  sub-action) MUST include `type` with one of `"text"`, `"checkbox"`, `"dropdown"`. Dropdowns keep
  their options in the existing `multiValues`.
- **FR-006**: `PUT /actionlets/{actionletId}` MUST take `{"parameters": {key: value}}`, update the
  sub-action's settings, keep its ID and position, and return the updated sub-action. The body
  replaces all settings: the client sends every setting, and a setting left out, sent as `null` or
  sent empty MUST be cleared (saved as blank, read back as `null`). This holds for settings that only
  accept emails or user IDs too: an empty value is valid and is never a 500.
- **FR-007**: `PUT /actionlets/{actionletId}` MUST return 404 for an unknown sub-action ID, 400 when a
  setting value fails the setting's own validation (emails, user IDs), and 500 when the settings
  cannot be saved. A rejected or failed update MUST leave the saved settings unchanged.

**Reorder**

- **FR-008**: `PUT /actions/{actionId}/actionlets/_reorder` MUST take `{"actionletIds": [...]}`
  holding every sub-action ID of the action exactly once, in the new order, save the order in one transaction, and return the new list.
- **FR-009**: The reorder MUST return 400 and write nothing when the list is missing, misses an ID,
  contains an unknown ID or another action's sub-action, or repeats an ID. It MUST return 404 for an
  unknown action.
- **FR-010**: After a reorder, firing the action MUST run the sub-actions in the new order.

**Security**

- **FR-011**: Both new write endpoints MUST require a backend user with Workflow Schemes access and
  MUST return 403 otherwise, even when nothing would be written (a sub-action whose type has no
  settings, or an empty reorder). The access check MUST run before any 404 and before any check
  against stored data (unknown or foreign IDs in a reorder). A malformed body MAY be rejected with 400
  first, since that reveals nothing about stored data.
- **FR-012**: `whoCanUse` and sub-action `parameters` MUST be returned only to users with Workflow
  Schemes access. Other users MUST get the same responses as today, with those keys absent.
- **FR-013**: Both new endpoints MUST return 401 to requests with no logged-in user or a user who is not
  a backend user.
- **FR-018**: Each endpoint MUST follow the access, visibility and error rules in "Security per
  endpoint".

**Compatibility**

- **FR-014**: Reading an action and its sub-actions and saving them back unchanged MUST leave the
  roles, sub-actions, order and settings exactly as they were.
- **FR-015**: Every existing field and endpoint MUST behave as before, apart from
  `hasOnlyBatchActionlet` returning the real value.
- **FR-016**: The legacy JSP workflow screens MUST keep working unchanged, except that a failed
  settings save now shows an error instead of a false success.
- **FR-017**: `openapi.yaml` MUST be regenerated, with typed schemas for the new request and response
  shapes.

### Key Entities

- **Action**: a workflow button that moves content (for example "Publish"). Has a who-can-use list of
  roles and an ordered list of sub-actions.
- **Sub-action**: one actionlet attached to an action, with an ID, a position and saved settings.
- **Actionlet type**: what a sub-action does (for example Send Email). Some can only run in bulk.
- **Setting definition**: one setting an actionlet type has: name, type (text, checkbox, dropdown),
  default value and, for dropdowns, options.
- **Saved setting**: a sub-action's value for one setting.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A round trip (read an action and its sub-actions, save them back unchanged) changes 0
  roles, 0 sub-actions, 0 positions and 0 settings.
- **SC-002**: Everything the legacy action editor reads or writes about an action's roles and
  sub-actions (add, delete, save settings, reorder) can be done through REST alone, with role names
  looked up through the existing roles API.
- **SC-003**: 100% of rejected writes (403, 404, 400) leave the stored data unchanged.
- **SC-004**: Users without Workflow Schemes access see 0 roles and 0 sub-action settings in
  `GET /actions/{actionId}` and `GET /actions/{actionId}/actionlets`.
- **SC-005**: Existing clients of these endpoints (legacy screens, content editors, current API
  tests) keep working with no change.

## Assumptions

- "Workflow Schemes access" is the access check other workflow writes already use. It also requires
  an enterprise license, so on a community license no user gets `whoCanUse` or sub-action
  `parameters`, and the new writes return 403.
- Roles are returned as role IDs because that is how they are stored and the only format the save
  resolves.
- The editor reloads the sub-action list after adding one; the add endpoint is not changed.
- Out of scope: the response of `POST`/`PUT /actions` (it does not include `whoCanUse`), returning the
  new ID when a sub-action is added, a single "save the whole action editor" endpoint, and removing
  the legacy `WfActionClassAjax`.
