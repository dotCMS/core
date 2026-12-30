# Issue Resolution Specification: Roles Tools tab shows a parent role's tool groups as granted to child roles

**Feature Branch**: `adrianjm-dotCMS/38929-roles-tools-direct-grants`

**Created**: 2026-12-08

**Status**: Draft

**Type**: Issue / Bug Resolution

**Related GitHub Issue**: [#38929](https://github.com/dotCMS/core/issues/38929)

**Input**: User description: "The Tools tab of the Angular Roles portlet shows a parent role's tool
groups as granted (grey, locked) on its child roles, but the server never grants them to the
child's members. Fix the UI only: the Tools tab shows the selected role's own tool groups, every
row can be toggled, and the server stays as it is. The Members tab is not changed."

## Problem Statement *(mandatory)*

In the Roles portlet, the **Tools** tab of a child role lists every tool group granted to any of
its ancestor roles as granted: the checkbox is checked, greyed out and locked, and a "Granted From"
chip names the ancestor. The server does not give those tool groups to the child role's members. A
user who holds only the child role gets only the tool groups granted to the child role itself.

So the screen tells an admin that a role's members have access they do not have. The lock makes it
worse: the only grant the server honours for the child role is a direct one, and the screen
refuses to make it, because the row looks inherited already.

**Severity / Impact**: Medium. It affects every admin setting up a role hierarchy and every user
who holds a child role:

- the admin menu of those users is missing the tool groups the screen says they have;
- if the child role has no tool group of its own, its members cannot log in to the back end
  (login requires at least one tool group) and see the generic "authentication failed" message,
  which looks like a wrong password;
- endpoints gated on a portlet (`requiredPortlet`, e.g. `/api/v1/publishing` since #38660)
  return 401 to API users who hold only the child role.

## Reproduction *(mandatory)*

**Environment**: dotCMS built from `main` (reproduced on `dotcms/dotcms:nightly_20261206` on
localhost:8080, 2026-12-08). The Angular Roles portlet (`/dotAdmin/#/roles`), any browser.

**Steps to Reproduce**:

1. In Roles, create a role **Parent**, and a role **Child** whose parent is Parent.
2. On Parent's Tools tab, grant **Dashboard** and **Settings**.
3. On Child's Tools tab, grant **Marketing**.
4. Look at Child's Tools tab again.
5. Create a back-end user, assign it **only** Child and Back-end User (not Parent), and log in as
   that user, or call `GET /api/v1/menu` with an API token for that user.

**Expected Behavior**: Child's Tools tab shows only Marketing as granted. Dashboard and Settings
are unchecked and can be checked, which grants them directly to Child. The user's menu matches
what the tab shows.

**Actual Behavior**: Child's Tools tab shows Marketing, Dashboard and Settings as granted.
Dashboard and Settings are greyed out, locked, and carry a "Parent" chip. The user's menu
(`GET /api/v1/menu`) contains only Marketing, and `GET /api/v1/portlet/roles/_doesuserhaveaccess`
(a portlet in Settings) returns `false`.

**Reproducibility**: Always, for any role whose ancestors have tool groups.

## Scope of Investigation *(mandatory)*

- **Affected area**: admin UI, the Angular Roles portlet, Tools tab
  (`core-web/libs/portlets/dot-roles`).
- **Suspected surface**: frontend only. The server-side tool-group lookup (legacy
  `com.dotmarketing.business.LayoutAPIImpl.loadLayoutsForUser`, which reads only the roles assigned
  directly to the user) is the intended rule and is not changed.
- **Related known decisions**:
  - The legacy Roles & Tools screen (removed in ec9bca1a23, #38775) loaded only the selected role's
    own tool groups (`RoleAjax.loadRoleLayouts` → `LayoutAPI.loadLayoutsForRole`), the same rule
    the server applies. The ancestor walk was introduced with the Angular migration (8aa10130d4).
  - Role membership is inherited the other way: holding a role implies holding its **children**
    (`RoleFactoryImpl.loadRolesForUser`). That is why the Members tab rightly lists an ancestor's
    users on a child role, and why it is out of scope here.

## Root-Cause Hypothesis

`loadToolGroups` in `dot-roles.store.ts` walks the selected role's ancestor chain
(`collectAncestorChain`), asks for each ancestor's tool groups, and marks a group as granted when
any role in the chain has it, recording that ancestor as `grantedFromRoleId`. The Tools tab then
treats every row whose `grantedFromRoleId` is not the selected role as inherited and locks it. The
rule was copied from the Members tab, where it is correct, to tool groups, where the server does
not apply it.

## Fix Scope & Non-Goals *(mandatory)*

**In scope**:

- The Tools tab reads only the selected role's own tool groups. A tool group is shown as granted
  if and only if it is granted directly to that role.
- No tool-group row is locked because of an ancestor. Every row can be checked or unchecked,
  subject only to the existing locks (the role does not allow layout edits, or a save is running).
- Checking a tool group that an ancestor also has grants it directly to the selected role.
- The "Granted From" column is removed: with only direct grants, every chip would repeat the
  selected role's own name. Its i18n key is removed with it.
- The header's tool-group count keeps counting the granted rows, which now are the direct grants.
- The Tools tab no longer depends on finding the role's ancestors: a selected role that is in
  neither the loaded tree nor the search results loads its tool groups instead of showing the
  error state.

**Explicitly out of scope / non-goals**:

- Any server change. Tool groups stay non-inherited for login, the admin menu and
  `requiredPortlet` checks (`LayoutAPIImpl`, `RoleFactoryImpl` unchanged).
- The Members tab and its ancestor walk (`loadMembers`), which match the server's rule.
- Showing ancestors' tool groups as information. If wanted, it is a separate change.
- Creating, editing or deleting tool groups.
- Repairing existing data: nothing was stored wrong, the screen only displayed it wrong.

## Regression Risk *(mandatory)*

- **Blast radius**: the Roles portlet only, in the store (`loadToolGroups`, `saveToolGroups`'
  optimistic patch, `toolGroupCount`), the Tools tab component and template, and the
  `DotRoleToolGroupRow` model. `collectAncestorChain` stays in use by `loadMembers`, which must keep
  working unchanged.
- **Backward compatibility**: no REST, DB or index change. The endpoints the tab calls
  (`GET /api/v1/roles/layouts`, `GET /api/v1/roles/{roleId}/layouts`,
  `POST /api/v1/roles/layouts`) are unchanged; the tab simply stops calling
  `GET /api/v1/roles/{ancestorId}/layouts` for ancestors. The POST already sent only direct
  grants, so what gets saved does not change.
- **Data considerations**: none.

## Acceptance & Verification *(mandatory)*

- **AC-001**: For a child role, the Tools tab shows as granted exactly the tool groups granted
  directly to that role. A tool group granted only to an ancestor is shown unchecked.
- **AC-002**: A tool group granted to an ancestor is not locked on the child role: checking it
  sends the child's direct grants plus that group to `POST /api/v1/roles/layouts`, and it is then
  shown as granted.
- **AC-003**: Loading the Tools tab requests the tool groups of the selected role only, never of
  its ancestors.
- **AC-004**: The Tools tab has no "Granted From" column.
- **AC-005**: A selected role that is in neither the loaded tree nor the search results loads its
  tool groups (status `LOADED`), instead of the error state.
- **AC-006** (regression): the existing locks still apply. Every row is locked when the role does
  not allow layout edits, and while a save is running. Optimistic paint, rollback on failure,
  no-flicker reconcile and the cross-role race guard keep working.
- **AC-007** (regression): the Members tab still lists an ancestor's users on a child role, tagged
  with that ancestor.
- **AC-008**: With the repro above, the user's effective menu (`GET /api/v1/menu`) contains
  exactly the tool groups the Tools tab shows as granted for Child.
- **Verification method**:
  - Jest/Spectator, `dot-roles.store.spec.ts` (`loadToolGroups`, `saveToolGroups`): AC-001,
    AC-003, AC-005, AC-006.
  - Jest/Spectator, `dot-role-tools-tab.component.spec.ts`: AC-002, AC-004, AC-006.
  - Existing `loadMembers` tests stay green: AC-007.
  - Manual, on a local instance with the repro data: AC-008, plus a check that granting Dashboard
    directly to Child adds it to the user's menu.
  - Run: `cd core-web && pnpm nx test portlets-dot-roles-portlet`.

## Assumptions

- The server's rule (tool groups come only from the roles assigned directly to the user) is the
  intended one. It has not changed since the initial import, and the legacy screen showed it that
  way.
- Removing the "Granted From" column is acceptable to the team: the column only existed to tell
  inherited grants from direct ones, and there are no inherited grants left to show.
