# Issue Resolution Specification: A content type with no workflow scheme shows a blank workflow dialog and cannot save

**Feature Branch**: `issue-38648-edit-content-workflow-selector` (stacked on `issue-38655-edit-content-feedback`)

**Base**: stacked on `issue-38655-edit-content-feedback` (PR #38793, fixes 1-3 of #38655, which already has `main`
merged in), developer decision 2026-11-30. That branch provides the sidebar notice component and the layout top bar
this fix edits, so the two PRs do not conflict. The PR targets that branch until #38793 merges, then is retargeted to
`main`.

**Created**: 2026-11-30

**Status**: Draft

**Type**: Issue / Bug Resolution

**Related GitHub Issue**: [#38648](https://github.com/dotCMS/core/issues/38648) (pillar #38634)

**Input**: User description: "Issue #38648: New Edit Content: a content type with no workflow scheme shows a blank
workflow dialog and cannot save. Source brief with binding developer decisions: briefs/workflow-dialog.md. Spec and
implementation ship in ONE PR (developer decision), so no separate spec PR."

## Problem Statement *(mandatory)*

In the new Edit Content screen, when the content cannot be put on a workflow scheme, the author sees a yellow banner
above the form ("You haven't selected a Workflow yet. **Select a Workflow** to take action on this content."). The
link opens a "Select a Workflow" dialog whose dropdown is **empty**. The author cannot fire any workflow action, so
the content cannot be saved, and nothing explains why or what to do. The only way out is to leave the editor, open the
content type and assign a workflow there. The legacy editor does not have this dead end.

It happens most often with content types created through the REST API or MCP tooling, which frequently have no
workflow scheme assigned. It also happens when schemes are assigned but none of their first-step actions are usable
by this user in this state.

**Severity / Impact**: Critical (issue label). Any author opening content of an affected type is blocked from saving.
Reported by Professional Services on 2026-08-13.

## Reproduction *(mandatory)*

**Environment**: dotCMS `main` (2026-11-18), any instance (features are no longer license-gated, developer
2026-11-30), new Edit Content enabled for the content type.

**Steps to Reproduce**:

1. `POST /api/v1/contenttype` a minimal content type with one Text field and no `workflow` array.
2. Enable the new editor for it (content type metadata flag) and open `/content/new/<variable>`.
3. Click **Select a Workflow** in the banner.

Variant (schemes assigned, nothing usable): assign a scheme whose first step has no actions, or whose actions the user
has no permission on or are not shown on NEW+EDITING, then repeat steps 2-3.

**Expected Behavior**: The author is told what is missing and can act on it right where the workflow actions go: a
user allowed to edit the type can assign one or more workflow schemes to it from the editor; a user who is not allowed
is told to contact an admin; when schemes are assigned but no action is available, the author is told so (with a link
to the workflow schemes portlet when they have access to it). When several schemes are usable, the author picks one
inline.

**Actual Behavior**: An empty "Select a Workflow" dialog; no action can be fired and the content cannot be saved.

**Reproducibility**: Always, given a type with no scheme, or with schemes that yield no usable
first-step actions.

## Scope of Investigation *(mandatory)*

- **Affected area**: Content editing (new Edit Content screen), workflow selection in the sidebar Actions tab, and
  assigning workflow schemes to a content type from the editor.
- **Suspected surface**: Modern frontend only: `core-web/libs/edit-content` (store workflow feature, sidebar, layout).
  It uses existing REST endpoints unchanged (`GET /api/v1/contenttype/render/id/{id}`,
  `GET /api/v1/workflow/schemes/schemescontenttypes/{id}`, `GET`/`PUT /api/v1/contenttype/id/{id}`). No Java change;
  no `com.dotmarketing.*` change.
- **Related known decisions**: The plan consults `dotCMS/platform-adrs`. Known backend behaviour this fix relies on:
  a type with no scheme gets no fallback to System Workflow; the render endpoint already
  returns the type's assigned `workflows`; `schemescontenttypes` returns only non-archived schemes.

## Root-Cause Hypothesis

The selection dropdown is built from workflow **actions**, not schemes: the editor groups the actions returned by the
initial/default actions endpoints by scheme. A type with no scheme, or schemes whose first-step actions are all
filtered out for this user and state, therefore yields zero options. The "select a workflow" UI is shown whenever no
scheme is selected (`!currentSchemeId`), regardless of whether there is anything to select, so the author lands in an
empty dialog. (Confirmed from code in the brief; no browser repro yet.)

## Fix Scope & Non-Goals *(mandatory)*

**In scope** (developer decisions in the brief are binding):

- Replace the banner + dialog with an inline selector in the sidebar **Actions tab**, below the lock section and where
  the workflow action buttons go, driven by an explicit state matrix:
  - **R** read-only content or a historical version: no workflow message at all.
  - **L** workflow data still loading: a skeleton.
  - **A** the type has **no scheme assigned**: a warning naming the type, a multiselect of all non-archived schemes
    (loaded lazily) and an **Assign** button. Assigning saves the schemes to the content type, with no confirmation,
    shows a success toast and reloads the workflow actions.
  - **A-denied** the user may not edit content types (STRUCTURES write permission, checked up front, Q8), or the
    assign save returned **403** (the fallback, because that permission is general, not per type): "you don't have
    permission to assign one, contact your admin", with the multiselect and the Assign button disabled.
  - **S** schemes assigned, **2+ usable**, content not on one yet: a warning and a single select that applies the
    choice to this content without saving anything.
  - **N** schemes assigned but **no usable action** in the current state: "no workflow actions available for this
    step", with a link to the workflow schemes portlet list for users who can access it, otherwise "contact your admin".
  - **OK** a current scheme with actions: today's workflow action buttons. When the author may switch scheme
    (Q3), the single select stays above the buttons with the current scheme in it.
- Remember the scheme picked for a content type in this browser (localStorage) and pre-select it next time (Q5).
- Hide the sidebar's Workflow section while no scheme is current, since it would only show "Workflow -" (Q6).
- Remove the old entry points: the layout banner, the sidebar "Select a Workflow" dialog and link, and the pencil
  (change-scheme) button in the Workflow section. Switching moves to the inline select in the Actions tab (Q3).
- Reuse the sidebar notice component from #38655 (on the base branch) for the warning boxes.
- New i18n keys for the new texts; remove keys that become unused.

**Explicitly out of scope / non-goals**:

- Any backend change, including a fallback to System Workflow for types with no scheme (the developer chose
  assign-from-editor instead).
- Changing the content-type editor or moving `dot-workflows-selector-field` out of `apps/dotcms-ui`.
- A deep link to a single workflow scheme (the portlet has none; state N links to the list).
- Switching scheme on content that is already in a workflow step, or that has a reset action (as before: the old
  pencil showed only for new or reset content).
- Storing the remembered scheme on the server or per user; it is per browser only.
- Concurrent edits of the same content type in another tab (lost-update risk accepted and documented).

## Regression Risk *(mandatory)*

- **Blast radius**: The workflow selection state in the edit-content store is read by the sidebar, the layout top
  bar and the workflow actions; all three init paths (new content, existing content, new translation) feed it. The
  layout top bar is also edited by the #38655 PR (lock notice, required-error toast); stacking on that branch avoids a
  conflict. The side-panel (Content Drive) host renders the same editor.
- **Backward compatibility**: Assigning uses the full-document `PUT /api/v1/contenttype/id/{id}`. Sending the
  render-enriched content type, or a stale one, could clobber fields, layout or system action mappings, so the raw
  type is fetched immediately before the PUT and only `workflow` is changed. The PUT fails outright when a system
  action mapping points to a deleted action; that surfaces as an error toast. No DB schema, index mapping or API
  contract change.
- **Data considerations**: Assigning changes the content type for all its content (accepted by the developer, no
  confirmation step). No migration or data repair.

## Acceptance & Verification *(mandatory)*

- **AC-001**: Repro steps 1-2 no longer show an empty dialog. The Actions tab shows state A:
  a warning naming the type, a multiselect of the non-archived schemes and an Assign button disabled until something
  is selected.
- **AC-002**: Assigning one or more schemes saves them to the content type (raw type fetched, only `workflow`
  changed), shows a success toast naming the type, and loads the workflow actions; with exactly one resulting scheme
  it is selected automatically and the action buttons appear (state OK), so the content can be saved. With 2+
  resulting usable schemes, the first assigned one in the options' list order is selected and remembered (Q4, Q5),
  and the select stays above the buttons so the author can switch (AC-010); with none usable it shows state N.
- **AC-003**: When the assign save returns 403 (the backend requires the "Edit Permissions" permission on the content
  type to save it, `ContentTypeAPIImpl.save`; `ContentTypeResource.updateType` maps that to 403), state A-denied shows "contact your admin" with the multiselect
  and the Assign button disabled; no success toast. Any other error shows an error toast and keeps the selection in
  state A.
- **AC-013**: For a type with no scheme, the user's content-type write permission (`STRUCTURES` WRITE,
  `/api/v1/permissions/_bypermissiontype`) is asked once per editor; until it is known the area shows `loading`. A
  user without it gets A-denied from the start, with no options request and no save. A failed check counts as allowed,
  so the save's 403 still decides (Q8).
- **AC-004**: With 2+ usable schemes and no current scheme, state S shows a single select; choosing one selects that
  scheme for this content without saving anything, and the actions appear.
- **AC-005**: With schemes assigned but no usable action, state N shows "no workflow actions available for this
  step", with the portlet link only for users who can access the workflow schemes portlet.
- **AC-006**: Read-only content and historical versions show no workflow message.
- **AC-007**: The top-bar "select a workflow" banner, the "Select a Workflow" dialog and link, and the pencil button
  are gone; the top bar border no longer depends on the workflow warning.
- **AC-008** (regression): No new request on any init path (new, existing, translation); the scheme options are
  requested only in state A, once per content type. Existing workflow behaviour for types with a selected scheme is
  unchanged (the existing sidebar/workflow specs keep passing).
- **AC-009**: While the editor loads, or while an existing content's lock permission is still unknown, the workflow
  area shows a skeleton and no message (state L), so a read-only user never sees a message flash before it disappears.
- **AC-010**: Switching. In state OK the select stays above the action buttons, showing the current scheme, when the
  type has 2+ usable schemes, the content is new, a translation copy or reset (not in a workflow step), there is no
  reset action, and the content is editable; this is the old pencil's rule plus translation copies (Q3, Q7). Choosing
  another scheme switches the actions and step for this content without saving anything. Otherwise no select is shown
  in state OK.
- **AC-011**: Remembering. Picking a scheme in the select, or the default chosen by Assign, is saved for that content
  type in this browser's localStorage. Opening new or reset content of that type with 2+ usable schemes pre-selects
  the remembered one (state OK, with the select), if the type still has it; otherwise state S shows with no value.
  A single usable scheme always wins, and content already in a workflow step keeps its own scheme. Unreadable or
  unavailable storage counts as nothing remembered.
- **AC-012**: Hidden Workflow section. While no scheme is current (states A, A-denied, S, and N with no current
  scheme), the sidebar's Workflow section is not rendered; it shows while the workflow loads and once a scheme is
  current. The Locales section then drops its bottom border, since it is the last section.
- **Verification method**: Vitest + Spectator specs in `core-web/libs/edit-content`:
  `workflow-selection.feature.spec.ts` (state matrix, lazy options load, assign success/403/other error, save
  that succeeds with a failed reload, reload and auto-select), the new selector component spec (each state's UI and outputs), `dot-edit-content-sidebar.component.spec.ts`
  (selector vs action buttons, wiring), `dot-edit-content-sidebar-workflow.component.spec.ts` (dialog, link and pencil
  removed), `dot-edit-content.layout.component.spec.ts` (banner gone), and `content.feature.spec.ts` /
  `locales.feature.spec.ts` (no new init request). Manual QA (`:4200` against the backend)
  for states A, A-denied, S, N and OK, in full screen and in the side panel, including a type created through
  `POST /api/v1/contenttype` with no `workflow`. No backend test: no server code changes (Clarifications, Q1).

## Clarifications

### Session 2026-11-30

- Q1: The issue asks that "content types created via API are covered by an integration test". This fix changes no
  backend code; what about that criterion? → A: **No backend test.** Nothing on the server changes, so a backend test
  would only re-pin existing behaviour. The editor behaviour for an API-created type (`workflows: []`) is covered by the
  Vitest specs listed above, and by manual QA with a type created through
  `POST /api/v1/contenttype`. The reason is stated in the PR description (developer decision).
- Q2: Where is the decision to require a selection, instead of falling back to System Workflow, recorded? → A: **In
  this spec and the PR description only.** Nothing is posted to the GitHub issue (developer decision).

### Session 2026-12-01 (developer review of the PR, amends the approved spec)

- Q3: After a scheme is picked, can the author switch? → A: **Yes, as the old pencil allowed:** 2+ usable schemes,
  new or reset content, no reset action, editable content. The select stays above the action buttons (parity with the
  previous editor).
- Q4: Which scheme is selected after assigning several? → A: **The first assigned one in the options' list order**,
  regardless of click order.
- Q5: Should the pick be remembered? → A: **Yes, per content type, in localStorage**, for both a pick in the select
  and the default chosen by Assign; it pre-selects next time.
- Q6: When is the Workflow section hidden? → A: **Whenever no scheme is current**, because it would only show
  "Workflow -".
- Q7: Can a new translation copy switch too? The old pencil allowed only new and reset content, so a scheme
  pre-selected from memory on a copy could not be changed there. → A: **Yes.** A copy is not saved yet, like new
  content.
- Q8 (2026-12-01): A user who can't change content types saw Assign enabled and only learned it failed from the 403,
  with no clear message. → A: **Check the user's content-type write permission up front** and start in A-denied, with
  the picker and Assign shown disabled and the text "This content type doesn't have a workflow, and you don't have
  permission to assign one. Contact your admin." The 403 path stays as the fallback, with the same text and controls.
- Q9 (2026-12-01): After a 403 the disabled picker kept the refused pick, and the notice looked the same as an
  up-front denial. → A: **Clear the pick when the state becomes A-denied; after a 403 the notice is soft red (error),
  while a denial known up front stays yellow.** Same text.

## Assumptions

- The brief's developer decisions 1-12 (2026-11-30) are binding: inline selector in the Actions tab, both old entry
  points and the pencil removed, multi-scheme assign from the editor with optimistic 403 handling, no confirmation,
  read-only shows nothing, archived schemes excluded, lib-local `p-multiSelect`.
- `contentType().workflows` from the render endpoint is the source of truth for "assigned"; a type whose only scheme is
  archived counts as assigned and lands in state N.
- Features are no longer license-gated (developer, 2026-11-30), so state A shows on any instance. The backend still
  calls `hasValidLicense()` in `WorkflowAPIImpl.findSchemesForContentType`; if an instance ever reports System Workflow
  for a type with no scheme, that check is the cause.
- Spec and implementation ship in one PR for #38648, stacked on the #38655 PR (#38793).
