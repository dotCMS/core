# Feature Specification: Status filter on the Users list

**Feature Branch**: `adrianjm-dotCMS/issue-37955-users-portlet-ui-feedback`

**Created**: 2026-12-01

**Status**: Draft

**Input**: User description: "Users portlet (Beta) feedback, issue #38075: add a "Status" chip filter (All / Active / Inactive) to the users list that narrows results server-side via GET /api/v1/users/filter."

**Issue**: [dotCMS/core#38075](https://github.com/dotCMS/core/issues/38075) — "Users (Beta): add more filters to the users list" (parent #37955, epic #34736)

## Context

The Users portlet lists every user account with a search box (name, email or user ID) and a single
access chip, titled "Filter by" before this change and "Role" after it, that narrows the list by access type (All access, Back-end, Front-end, CMS
Administrator). Each account is either **active** (can sign in) or **inactive** (deactivated by an
administrator, cannot sign in). The list already marks inactive accounts with an "Inactive" badge,
but there is no way to show only one kind: to find the deactivated accounts an administrator has to
page through the whole list looking for the badge.

The UX review of the Users portlet (#37955) asked for more filters on the list. Of those, this spec
covers the one agreed so far: filtering by account status. A UI mock of the chip was shown to Product
for approval before this spec was written.

### UI adjustments shipped in the same PR (not specified here)

The same PR carries small UI fixes from the same UX review. They are listed for context only; this
spec does not define or test them:

- The access chip is titled **Role** instead of "Filter by" (options and behaviour unchanged).
- The create dialog's main button reads **Create** instead of "Create User".
- Slightly more spacing under the Roles tab header.
- A taller user dialog whose maximize animates (no animation when the user prefers reduced motion).
- Placeholder rows while the list loads for the first time.
- One request per sort click on the list.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Show only inactive accounts (Priority: P1)

*"Administrator" in these stories means anyone who can open the Users portlet: CMS Administrators and users given the Users portlet. Story 5 covers who may use the filter.*

An administrator reviewing access wants to see which accounts are deactivated, for example to
delete stale accounts or to reactivate someone who returned. They open the Status chip, choose
"Inactive", and the list shows only the deactivated accounts, across all pages, with the correct
total.

**Why this priority**: This is the reason the filter was requested. Inactive accounts are the
minority, so they are the ones that are hard to find today.

**Independent Test**: With a known set of active and inactive users, choose "Inactive" and check
that every row carries the Inactive badge, that no inactive user is missing, and that the total and
page count match the number of inactive users.

**Acceptance Scenarios**:

1. **Given** the list shows all users, **When** the administrator chooses "Inactive" in the Status chip, **Then** the list shows only inactive users, the chip reads "Status: Inactive" with a remove button, and the list is on page 1.
2. **Given** there are more inactive users than fit on one page, **When** "Inactive" is selected, **Then** the pagination counts only inactive users and every page holds only inactive users.
3. **Given** no user is inactive, **When** "Inactive" is selected, **Then** the list shows its existing empty state (the same one search and the Role chip show when nothing matches) and the chip stays on "Status: Inactive" so the user can clear it.

---

### User Story 2 - Show only active accounts (Priority: P2)

An administrator who is assigning work or auditing who can sign in wants to hide the deactivated
accounts. They choose "Active" and the list shows only accounts that can sign in.

**Why this priority**: Useful, but less urgent than finding inactive accounts: active accounts are
already most of the list.

**Independent Test**: Choose "Active" and check that no row carries the Inactive badge and that the
total equals the number of active users.

**Acceptance Scenarios**:

1. **Given** the list shows all users, **When** the administrator chooses "Active", **Then** the list shows only active users and the chip reads "Status: Active".

---

### User Story 3 - Go back to all accounts (Priority: P2)

After filtering, the administrator wants the full list back. They either choose "All" in the Status
chip or press the chip's remove button.

**Why this priority**: Without a way back the filter traps the user; it must ship with stories 1 and 2.

**Independent Test**: From a filtered list, choose "All" (and separately, press remove) and check that
the list equals the unfiltered list and the chip is back to its empty state.

**Acceptance Scenarios**:

1. **Given** "Inactive" is selected, **When** the administrator chooses "All", **Then** the chip shows only "Status" (no value, no remove button) and the list shows active and inactive users.
2. **Given** "Active" is selected, **When** the administrator presses the chip's remove button, **Then** the result is the same as choosing "All".
3. **Given** the Status chip is opened for the first time, **Then** the options are, in order, "All", "Active", "Inactive", and "All" is selected.

---

### User Story 4 - Combine status with search, access filter and sort (Priority: P3)

The administrator narrows further: for example, inactive back-end users whose name contains "smith",
sorted by last login. The status filter works together with the search box, the Role chip and
the column sort; none of them clears the others.

**Why this priority**: Expected behaviour of a filter bar, but the single-filter stories already
deliver the value.

**Independent Test**: Apply a search term, an access filter and a sort, then a status; check that the
rows satisfy all criteria and keep the sort order; then change the status and check the other three
stay applied.

**Acceptance Scenarios**:

1. **Given** a search term and the "Back-end" access filter are applied, **When** "Inactive" is selected, **Then** only inactive back-end users matching the term are listed.
2. **Given** the list is sorted by last login descending and is on page 3, **When** the status changes, **Then** the list goes to page 1 and keeps sorting by last login descending.
3. **Given** a status is selected, **When** the search term or access filter changes, **Then** the status stays selected and still applies.

---

### User Story 5 - Everyone who opens the Users list can filter by status (Priority: P1)

A user who can open the Users portlet, whether a CMS Administrator or someone given the portlet to
manage accounts, opens the list. The Status chip is there for them, because the list already shows
them which accounts are inactive (the "Inactive" badge). A back-end user who cannot open the Users
portlet, and so only ever sees users' names and emails elsewhere (for example in a user picker),
cannot use the status filter through the list service.

**Why this priority**: Who may filter decides whether the feature is useful to the people managing
accounts and whether account state leaks to anyone else, so it ships with story 1.

**Independent Test**: Sign in as a user with Users-portlet access who is not a CMS Administrator and
check that the Status chip is shown and filters; call the list service with a status as a back-end
user without the Users portlet and check that it is refused.

**Acceptance Scenarios**:

1. **Given** a signed-in CMS Administrator, **When** they open the Users list, **Then** the Status chip is shown.
2. **Given** a signed-in user who has the Users portlet but is not a CMS Administrator, **When** they open the Users list, **Then** the Status chip is shown and filtering by "Inactive" lists only inactive users.
3. **Given** a back-end user without the Users portlet, **When** they ask the list service for a status, **Then** the request is refused.

### Edge Cases

- A user is deactivated or reactivated from the edit dialog while the list is filtered by status: after saving, the list reloads and the user disappears from (or stays in) the list according to its new status.
- An administrator deactivates or reactivates several users in a bulk action while filtered: the list reloads under the current filter.
- The status filter is combined with criteria that match nobody: the list shows its existing empty state, and the chips stay as they are so the user can clear them. A dedicated "no users match" empty state for filtered lists is out of scope (the list has never had one; it would cover search and the Role chip too).
- A back-end user without the Users portlet (see FR-008) asks the list service for a status directly: the request is rejected, whatever the value.
- A caller sends a status value other than the two allowed: the request is rejected as invalid rather than ignored.
- Existing callers of the list service that do not send a status (user pickers, the permissions screen, other portlets) get exactly the same results as before this change.
- The system user and accounts being deleted stay excluded whatever the status, as they are today; the anonymous and default users follow the existing include rules.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: The Users list MUST show a "Status" chip filter next to the Role chip to every user who can open the Users portlet.
- **FR-002**: The Status chip MUST offer exactly three options, in this order: "All", "Active", "Inactive". Only one can be selected at a time, and "All" is selected when the list opens.
- **FR-003**: When "All" is selected the chip MUST show only its title ("Status"), with no value and no remove button, the same way the Role chip behaves when "All access" is selected. When "Active" or "Inactive" is selected the chip MUST show the title, the selected value and a remove button.
- **FR-004**: Choosing "Active" MUST list only users who can sign in; choosing "Inactive" MUST list only users who have been deactivated; choosing "All" or pressing remove MUST list both.
- **FR-005**: The filtering MUST be done by the server across the whole user set, not on the rows of the current page, so that the total count, the page count and every page reflect the filter.
- **FR-006**: Changing the status MUST send the list back to page 1 and keep the current search term, access filter and sort.
- **FR-007**: The status filter MUST combine with the search term and the access filter (a user is listed only if it matches all of them).
- **FR-008**: The list service MUST accept the status criterion only from callers who are already allowed to see account status in the list results: CMS Administrators and users with access to the Users portlet. Any other caller asking for a status MUST be refused with a "forbidden" answer, checked before the value, consistent with how the role filter is refused today.
- **FR-009**: The status criterion MUST be optional. When it is absent the list service MUST return exactly what it returns today, so existing callers are unaffected.
- **FR-010**: A status value other than active or inactive MUST be rejected as a bad request.
- **FR-011**: The API documentation of the list service MUST describe the new criterion, its allowed values, its default and who may use it.
- **FR-012**: The chip's title and option labels MUST come from the translatable message catalog, not be fixed text.
- **FR-013**: The status selection is not remembered between visits: reopening the portlet starts on "All".

### Key Entities

- **User account status**: whether an account is active (can sign in) or inactive (deactivated, cannot sign in). It is an existing property of every user account; this feature only lets the list be narrowed by it.
- **Users list query**: the set of criteria the list is built from — search term, access filter, sort, page and, new, status.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: An administrator can get a list of all inactive accounts in at most 2 interactions from the Users list (open the chip, choose "Inactive").
- **SC-002**: With the filter set to "Inactive", 100% of the listed users are inactive and 0 inactive users are missing, including when the result spans several pages.
- **SC-003**: The total shown with a status selected equals the number of users of that status that match the other criteria.
- **SC-004**: Every existing caller of the users list that does not use the new criterion returns the same results as before the change.
- **SC-005**: A back-end user who cannot open the Users portlet cannot learn, through the list service, which accounts are inactive.

## Assumptions

- The Users list has a single empty state today, used whether or not a filter is applied. This
  feature reuses it unchanged (decided by the developer on 2026-12-01, after manual validation
  showed the "No users match your search" state assumed by the issue does not exist on this list).

- "Active" and "Inactive" mean the existing account-active flag that the edit dialog toggles and that the list already shows as the "Inactive" badge; no new status (locked, pending, expired) is introduced.
- Everyone who can open the Users portlet sees the Status chip (FR-001). They already see the "Inactive" badge, so the filter shows them nothing new. Decided by the developer on 2026-12-01, reverting an earlier CMS-Administrator-only decision.
- The status selection is not stored in the URL or in browser storage, matching the Role chip.
- Labels are added in English only, the same as the Role chip labels; other languages fall back to English until translated.
- The filter does not change the row content or the existing "Inactive" badge.
- Delivery follows Spec-Kit; whether this goes as one PR or the spec-then-implementation pair is decided by the developer and reviewers.
