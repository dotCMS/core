# Feature Specification: Content Drive remembers the last search, filters, folder and view per user

**Feature Branch**: `issue-38092-content-drive-remember-state`

**Created**: 2026-12-17

**Status**: Approved (re-approved 2026-12-18 after Owner Decisions 5)

**Type**: New Feature

**Input**: GitHub issue dotCMS/core#38092. Content Drive forgets the user's work as soon as they
leave it: the search, its scope, the filters and the folder live only in the Drive's address, read
once when it opens. Content Drive should open on the user's last view, in a new tab, after a
browser restart and after logging out and back in, so they pick the work up where they left it.
The issue's acceptance criteria are the contract for this spec; where this spec departs from one,
it says so, with the owner's decision (Owner Decisions).

## Terms used in this spec

- **Address**: the Content Drive URL. While the user is in the Drive the address stays the source
  of truth, as today; the saved state only seeds it when the Drive opens.
- **Saved state**: a copy of the address's browsing params, kept in the browser for the signed-in
  user and one screen: `path` (the folder), `filters` (the search term and its scope, and every
  filter the address carries), `sort` and `isTreeExpanded` (the user's own expand or collapse of
  the folder tree). It holds them exactly as the Drive writes them into the address. Restoring
  writes them back into the address, so the Drive opens as it does from a link with those params,
  with every check the address already goes through.
- **Remembered view** (exists today, #37930): the list or grid view the user last picked with the
  view switcher, per screen. This feature restores it as today and does not change how it is
  saved: only the view switcher saves it.
- **All of the site's content**: the Drive's location when no folder is chosen (the address has no
  `path`). It is where the Drive goes today when the address's folder is missing and after a site
  switch. In this spec, "no folder" means this location.
- **Address with state**: an address that has a `path`, or a `filters` param that decodes to at
  least one filter. "Decodes" is the same parsing the Drive does today to decide whether an
  address has instructions: it does not wait for the content type, language or workflow checks.
  An address whose filters are only the defaults the Drive seeds (the default language, the shared
  assets toggle) still counts, because the Drive writes those into every address it shows.
- **Dialog params**: the address params that open something on top of the list: an item's edit
  panel (new or legacy editor) or a folder dialog. They are not state.
- **Screen**: the portlet showing the Drive, identified by its portlet id, the key the remembered
  view already uses. Today only Content Drive itself shows the Drive; custom tools will show it
  once #37931 ships, each under its own portlet id.
- **Content type offer**: the row Content Drive shows after the user came from the Content Types
  editor, offering that content type's content (User Story 5).

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Content Drive opens where the user left it (Priority: P1)

An author searches, filters to the content they work on, opens a folder, sorts the list and picks
the grid view. They leave for another screen, open a new tab, close the browser, or log out and
come back the next day. Today Content Drive opens clean every time and they rebuild the view by
hand. With this feature, opening Content Drive from the menu shows exactly the view they left:
same search and scope, same filters, same folder, same sort, same view and same folder tree state.

**Why this priority**: It is the feature. Everything else protects it or cleans up around it.

**Independent Test**: In Content Drive, set a search term with a non-default scope, any two
filters, a folder, a sort and the grid view, and collapse the folder tree. Open Content Drive from
the menu, then in a new tab, then after closing and reopening the browser, then after logging out
and back in as the same user. Each time the Drive shows that same view, and the address carries
the folder, the filters, the sort, the tree toggle and the view.

**Acceptance Scenarios**:

1. **Given** the user changed the search, its scope, a filter, the folder, the sort or the tree
   toggle, **When** they open Content Drive again from the menu with nothing in the address,
   **Then** the Drive shows that state, and the address reflects it (the folder, the filters
   including the search and scope, the sort, the tree toggle and the view).
2. **Given** the user left Content Drive with some state, **When** they open it in a new tab, after
   restarting the browser, or after logging out and signing back in as the same user, **Then** the
   Drive restores that state.
3. **Given** the user has no saved state for this screen in this browser, **When** they open
   Content Drive, **Then** it opens on the default view, as today.
4. **Given** the user cleared all filters but stayed in a folder, **When** they open Content Drive
   again, **Then** it opens in that folder with no filters beyond the defaults the Drive always
   writes into its address (as today, the default language).
5. **Given** the user had an item's edit panel or a folder dialog open when they left, **When**
   they open Content Drive again from the menu, **Then** it opens on the list with the restored
   state and no panel or dialog open.
6. **Given** the user was on a later page of results, with a non-default number of rows per page
   and some items selected, when they left, **When** they open Content Drive again, **Then** it
   opens on the first page, with the default rows per page and nothing selected.

---

### User Story 2 - An address with state wins (Priority: P1)

A user opens a bookmark, a shared link, a reload, or a redirect from another screen that already
says what to show. The Drive must show exactly that, not the saved state, and from then on the
saved state follows what the user sees.

**Why this priority**: Links, reloads and redirects must stay reliable.

**Independent Test**: With a saved state in place, open a Content Drive address that names a
different folder or different filters. The Drive shows the address's state. Open Content Drive from
the menu: it now shows the address's state, because that replaced the saved state.

**Acceptance Scenarios**:

1. **Given** a saved state exists, **When** the user opens an address with state, **Then** the
   Drive shows exactly what the address says and ignores the saved state for that visit.
2. **Given** the scenario above happened, **When** the user later opens Content Drive with nothing
   in the address, **Then** it shows the state of that visit (the address replaced the saved
   state, and changes made during the visit were saved as usual).
3. **Given** a saved state exists, **When** the user opens an address whose only params are dialog
   params, **Then** the dialog or panel opens and the saved state is restored behind it.
4. **Given** the Drive is open, **When** the user opens or closes an edit panel or a folder dialog,
   **Then** the saved state does not change.
5. **Given** the user moved through several states in the Drive, **When** they press Back or
   Forward, **Then** the Drive shows the state of that history entry, as today, and that state is
   saved like any other change.
6. **Given** a saved state exists, **When** the user opens an address that has only a view param,
   a tree toggle param, a sort param, or any mix of them (no `path`, no filters), **Then** the saved
   state is restored, and each of those address params wins over the remembered view, the saved
   tree toggle and the saved sort respectively.
7. **Given** a saved state exists, **When** the user opens an address whose `filters` param
   decodes to nothing, **Then** the address counts as having no state and the saved state is
   restored.

---

### User Story 3 - Every change is saved, per user and per screen (Priority: P1)

Each change the user makes is saved right away, for the signed-in user only and for the screen
they are in. Two people sharing a browser never see each other's saved state.

**Why this priority**: Restoring is only as good as what was saved; per-user separation is a
privacy expectation on shared machines.

**Independent Test**: Sign in as one user, set a state and log out. Sign in as another user on the
same browser: Content Drive opens on that user's own saved state, or the default. The per-screen
key is proven in unit tests with two portlet ids, as the remembered view is today.

**Acceptance Scenarios**:

1. **Given** the Drive is open, **When** the user changes the search term, its scope, any filter,
   the folder, the sort or the folder tree toggle, **Then** the saved state for that user and
   screen holds the new value.
2. **Given** the user clears all filters, **When** the saved state is read next, **Then** it holds
   only the filters the Drive's address holds after clearing (the defaults it seeds), and the
   folder is still saved.
3. **Given** two users sign in one after the other on the same browser, **When** each opens Content
   Drive, **Then** each gets their own saved state.
4. **Given** two screens with different portlet ids show the Drive, **When** the user changes the
   state on one, **Then** the other's saved state is unchanged (unit test; no second screen shows
   the Drive until #37931 ships).
5. **Given** a side panel opened on a narrow window and the folder tree collapsed on its own,
   **When** the saved state is read next, **Then** it holds the user's last own toggle. The
   automatic collapse only lasts while the panel is open, so it is never saved (FR-008).

---

### User Story 4 - Sites, folders and values that are not there (Priority: P2)

The saved state never carries a site: the site selector owns it. The saved folder and filters are
written into the address on whatever site the Drive opens on, and from there they go through the
checks every address already goes through (#38089): a folder that doesn't exist gives way to all of
the site's content with the "Folder not found" message, and a filter value that doesn't exist is
dropped from the filters and the address before the first search. This feature adds no checks of
its own.

**Why this priority**: A saved state from one site, or from before a type or language was removed,
must never break the Drive.

**Independent Test**: Save a state with a folder that exists only on site A and a content type
filter. Switch the site selector to site B outside the Drive, delete the content type, then open
Content Drive: it shows all of site B's content with "Folder not found", the content type is gone
from the filters, the other filters stay, and the saved state now holds what the Drive shows.

**Acceptance Scenarios**:

1. **Given** a saved folder, **When** the Drive opens on a site where that folder exists, **Then**
   the Drive opens that folder on the current site.
2. **Given** a saved folder, **When** the Drive opens on a site where that folder does not exist,
   **Then** the Drive behaves exactly as it does for an address naming that folder (all of the
   site's content, the "Folder not found" message), and the saved state then holds no folder.
3. **Given** a saved content type, language or other filter value that no longer exists, **When**
   the Drive opens, **Then** that value is dropped exactly as it is from an address, the rest is
   kept, and the saved state then holds what the Drive shows.
4. **Given** the Drive is open in a folder, **When** the user switches site with the site selector,
   **Then** the Drive behaves as today: it keeps the filters, search, sort and view, and shows all
   of the new site's content; the saved state then holds no folder, the natural result of the
   switch. *(Owner decision: this replaces the issue's "applies the saved folder path to the new
   site".)*
5. **Given** the stored value is damaged (not readable, or a param that isn't text), **When** the
   Drive opens, **Then** it opens on the default view, or ignores only the param that isn't text,
   with no message, and the next change overwrites the stored value.

---

### User Story 5 - Coming from the Content Types editor: an offer, not a filter (Priority: P2)

Today, after the user opens a content type in the Content Types editor, the next Content Drive
visit in that tab silently filters to that type (#37903). With the saved state restoring the
user's last search, applying the type silently would throw that search away. Instead, the Drive
opens on its normal state and offers the type in a row above the list.

**Why this priority**: Keeps the convenience #37903 added without breaking the main feature.

**Independent Test**: With a saved state in place, open any content type in the Content Types
editor and then open Content Drive. The Drive shows the saved state and the offer row. Click its
link: the Drive filters to that type. Open the Drive again: no row.

**Acceptance Scenarios**:

1. **Given** the user opened or saved a content type in the Content Types editor, **When** they
   open Content Drive in the same tab, **Then** the Drive opens on its normal opening state (the
   address, the saved state or the default) and shows the offer row for that content type; the
   filters are not changed on their own.
2. **Given** the offer row is shown, **When** the user clicks its link, **Then** the Drive resets
   to that type's content: it goes to all of the site's content (no folder), clears every filter
   and the search, and applies only that content type, with the defaults the Drive seeds on a fresh
   open (the default language). The sort, the view and the tree toggle stay. The Content Type
   filter shows the selection, the address reflects it, it is saved, and the row goes away.
   *(Owner decision 6: a user who asks to see a type's content must see it, not an empty list
   from other filters, and content they create next shows up.)*
3. **Given** the offer row is shown, **When** the user closes it with its close icon, **Then** the
   row goes away and nothing else changes.
4. **Given** the row was shown once (clicked, closed, or left alone), **When** the user opens
   Content Drive again without opening a content type in the editor again, **Then** no row is
   shown.
5. **Given** the Drive's type selection is already exactly that one content type (no other content
   type and no base type filter), **When** it opens, **Then** no row is shown.
6. **Given** the user opened a form or a system content type in the editor, **When** they open
   Content Drive, **Then** no row is shown. Opening one of these after a regular type withdraws the
   regular type's offer, as the last type opened wins today.
7. **Given** the user opened two content types in the editor one after the other, **When** they
   open Content Drive, **Then** the row offers the last one.
8. **Given** the handed-over content type no longer exists, the user can't read it, or its check
   fails, **When** the Drive opens, **Then** no row is shown.

---

### Edge Cases

- **Search and folder together**: starting a search today moves the Drive to all of the site's
  content. The saved state holds whatever the Drive shows after each change, so it never holds a
  combination the Drive itself could not show.
- **The Drive opens before the site is known**: the saved state is applied once, with the site
  that loads; a site that loads later is a site switch (User Story 4), not a second restore.
- **Back to the first entry**: pressing Back to the address the Drive opened with shows what that
  address shows, as today; restoring happens only when the Drive opens.
- **Two tabs open**: each tab keeps its own state while open; a change in one tab never changes
  what the other shows. The saved state holds the last change made in either tab, and opening the
  Drive anew restores that.
- **Logging out** does not remove the saved state, and the logout cleanup stays as it is today.
- **Login As**: the Drive opens on the administrator's saved view and saves nothing; the
  administrator's view is the same after Login As ends, whether it ends inside or outside the
  Drive (FR-015).
- **Storage refused**: the storage layer keeps writes in memory for the page load, so the Drive adds
  nothing (FR-017).
- **A folder the user can no longer read**: restoring it behaves as an address naming it does
  today, the search error row; the user leaves it by picking another location, which is saved.

## Requirements *(mandatory)*

### Functional Requirements

**Opening order**

- **FR-001**: When Content Drive opens with an address with state, the Drive MUST use the address
  and ignore the saved state for that visit.
- **FR-002**: When the address has no state and a saved state exists for the user and the screen,
  the Drive MUST write the saved params into the address, replacing the current history entry (no
  new Back step), and open exactly as it does for an address with those params. A param the
  address already carries wins over the saved one (FR-005).
- **FR-003**: When neither the address nor the saved state has state, the Drive MUST open on the
  default view, as today.
- **FR-004**: Dialog params MUST NOT count as state. The panel or dialog they name MUST open as
  today, with the saved state restored behind it.
- **FR-005**: An address's view param, tree toggle param and sort param MUST NOT count as state on
  their own. When present, each wins over the remembered view, the saved tree toggle and the saved
  sort respectively.
- **FR-006**: Restoring happens once per opening of Content Drive. Browser Back and Forward MUST
  keep re-reading the address as today; they never read the saved state.

**What is saved**

- **FR-007**: The saved state MUST hold the address's `path`, `filters`, `sort` and
  `isTreeExpanded` params, as the Drive writes them into the address.
- **FR-008**: The saved state MUST NOT hold the site, the page of results, the rows per page, the
  selection, open panels or dialogs, the automatic tree collapse when a side panel opens on a
  narrow window, or the view. When custom tools gain locked content types (#37931), those MUST
  stay out of the saved state too, whichever of the two tickets ships second.
- **FR-009**: Sort MUST become an address param (owner decision), named `sort`, holding the field
  and the order the Drive already sends to the server (`sort=<field>:<order>`):
  - The Drive writes it whenever the sort differs from the default sort, and removes it when the
    sort returns to the default, so an address with state and no `sort` param opens on the
    default sort (an address without state restores the saved sort, FR-002). A sort change
    replaces the current history entry, as a filter change does (no new Back step).
  - When the Drive opens with it, or Back or Forward restore it, the Drive applies it. Back and
    Forward compare it with the shown sort like the other browsing params and re-hydrate only when
    something differs.
  - An address sort is accepted when the field is not empty and the order is one the Drive knows;
    any field is accepted, as the live Drive lets the user sort by a content type's own list
    field. A malformed one is ignored silently and the default sort applies, as with any other
    address value.
  - A restored saved sort is written into the address with the rest (FR-002).
- **FR-010**: Every change to the search term, its scope, a filter, the folder, the sort or the
  folder tree toggle MUST update the saved state, whatever caused it (the user, an address with
  state the Drive opened with, Back or Forward, a site switch, a value the address checks dropped).
  In practice: whenever the Drive writes those params into its address, it saves them. The view is saved
  only by the view switcher, as today: an address's view and a tool's default view never change
  the remembered view.
- **FR-011**: Clearing all filters MUST leave the saved state with no filters, and MUST keep the
  saved folder.
- **FR-012**: Opening or closing an edit panel or a folder dialog, changing the page or the rows
  per page, and selecting items MUST NOT change the saved state.

**Per user, per screen, storage**

- **FR-013**: The saved state MUST be kept per signed-in user, in the browser's persistent storage,
  declared in the application's single registry of browser storage entries next to Content
  Drive's existing entries, and read and written only through the application's browser storage
  layer (no direct storage access).
- **FR-014**: The saved state MUST be kept per screen, keyed by portlet id the same way the
  remembered view is.
- **FR-015**: Login As is temporary. Writes made during it MUST NOT reach browser storage, and
  it MUST NOT overwrite the administrator's saved values. The Drive relies on the browser storage layer's
  existing rule (during Login As, per-user entries read the administrator's values and keep writes
  in memory until the reload) and adds no handling of its own. The storage layer MUST also cover
  the switch itself: once the signed-in user or the Login As state changes within a page load
  (Sign In As, Sign Out As), every per-user write MUST stay in memory until the page reloads, so a
  screen still open from before the switch can't write over the administrator's values. A user
  who logs in themselves always gets their own values (Owner Decisions 7).
- **FR-015a**: Sign In As and Sign Out As reload the page at its current address, as today. When
  Content Drive opens on the page that reload brings, it MUST show that address as usual (FR-001)
  but MUST NOT save it: the address belongs to the session that just ended. The user's next change
  saves as usual (FR-010). A value the address checks drop after that opening counts as a change, so
  it is saved too (FR-010). Opening the Drive any other way, a link included, saves as usual.
- **FR-016**: Logging out MUST NOT remove the saved state.
- **FR-017**: When the browser refuses to store, the Drive MUST NOT fail; it relies on the storage
  layer, which keeps the value in memory for the page load.
- **FR-018**: A change made in one tab MUST NOT change what another open tab shows. The saved state
  is read once when the Drive opens and written on each change; it is not followed live.

**Site and folder**

- **FR-019**: The saved folder MUST be applied to the site the site selector has when the Drive
  opens. The saved state MUST NOT change which site the Drive opens on.
- **FR-020**: Restored params MUST go through exactly the checks an address goes through today
  (#38089): a missing folder, and filter values that don't exist, are handled as they are for an
  address, and the result is saved (FR-010). The Drive MUST NOT add checks, messages or first-search
  handling of its own for restored values.
- **FR-021**: A folder named by the address MUST keep today's behavior.
- **FR-022**: Switching site while the Drive is open MUST keep today's behavior (filters, search,
  sort and view kept; all of the new site's content shown), and the saved state follows it
  (FR-010). *(Departs from the issue's Site criterion by owner decision; Owner Decisions 1.)*
- **FR-023**: A stored value the storage layer can't read MUST be treated as no saved state
  (FR-003), with no message. A saved param that isn't text MUST be ignored alone, with no message.
  The next save overwrites the stored value. The storage entry's check MUST accept any object, so
  one bad param never deletes the others.

**Content type offer**

- **FR-026**: Opening or saving a content type in the Content Types editor MUST hand the content
  type's variable to Content Drive as a one-time handoff through the browser storage layer
  (per browser tab, read once and removed). The session storage methods added for #37903 MUST be
  removed, and a value left under their old key MUST be ignored. Forms and system types MUST NOT
  be handed over, and opening one MUST withdraw any pending handoff (the last type opened wins).
- **FR-027**: When the Drive opens on Content Drive's own screen and a handoff is pending, it MUST
  read it once (removing it), open on its normal state (FR-001 to FR-003), and show the offer row
  when the type's check answers found and the Drive's type selection is not already exactly that
  one content type with no base type filter. Any other screen MUST NOT read the handoff or show the row.
- **FR-028**: The offer row MUST reuse the layout of the row shown when a search fails (a small
  full-width message with a link button on the right), with info severity and a close icon. Its
  message reads "You just opened the {content type name} content type." and its link reads
  "Show its content", where the name is the display name from the type's check.
- **FR-029**: Clicking the link MUST reset the Drive to that type's content (User Story 5,
  scenario 2): all of the site's content, no search, no filter but that content type and the
  seeded defaults, with the sort, view and tree toggle kept. The Content Type filter MUST show the
  new selection. The Drive MUST update the address, save it (FR-010), and remove the row.
- **FR-030**: Closing the row MUST remove it without changing anything else. A handoff shows its
  row at most once.

### Key Entities

- **Saved state**: per user and per screen. Holds the address's `path`, `filters`, `sort` and
  `isTreeExpanded` params as text, exactly as the Drive writes them. Missing or unreadable means
  "nothing saved" (FR-023).
- **Remembered view** (exists today): per user and per screen; unchanged by this feature.
- **Content type handoff**: one-time, per browser tab. Holds the variable of the last content type
  opened in the editor. Read once by Content Drive's own screen.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A user who leaves Content Drive with any state gets it back with zero extra clicks
  when they open it again from the menu, in a new tab, after a browser restart, or after logging
  out and back in.
- **SC-002**: Every Content Drive address with state opens exactly as it does today, whatever is
  saved.
- **SC-003**: Two users on the same browser never see each other's saved state.
- **SC-004**: No saved value (deleted type, removed language, missing or unreadable folder, corrupt
  data, storage refused) stops Content Drive from opening or shows an error.
- **SC-005**: After the Content Types editor, the user reaches that type's content in Content Drive
  with one click, without losing the view they had.

## Legacy Considerations *(dotCMS-specific, mandatory)*

- **Existing behavior touched**: Content Drive's opening logic and address handling, Back and
  Forward, the remembered view per screen (#37930, unchanged), and the content type handoff from
  the Content Types editor (#37903), which changes from an automatic filter to an offer. The
  address checks from #38089 are reused as they are.
- **Backward-compatibility expectations**: Every Content Drive address that works today opens the
  same way. Back, Forward and the site switch behave as today, plus the new `sort`
  address param (FR-009): an address without it opens on the default sort, as today, so old links
  keep working. The remembered view
  keeps its stored values. Logout cleanup is unchanged. The old #37903 session key is ignored; the
  storage layer's startup sweep does not remove it, because it has no `dotcms:` prefix.
- **Known related decisions**: the browser storage guide (`docs/frontend/BROWSER_STORAGE.md`):
  every entry is declared in the single registry, per-user entries follow the Login As rule
  (this feature adds the switch guard, FR-015),
  one-time values are handoffs read once. The address stays the source of truth while the user is
  in the Drive (#38089 site switch, #37759 dialog params, #37930 view). Custom tools in the Drive
  (#37931) are not built yet; FR-008 and FR-014 prepare for them. Frontend only; no backend change.

## Out of Scope

- Pagination and rows per page, selection, open panels and dialogs, the automatic tree collapse and
  the site (FR-008).
- Any change to the browser storage layer beyond the switch guard (FR-015).
- Any backend change: the Drive already gets everything it needs from existing endpoints.
- Saving state on the server or across browsers or devices.
- Building custom tools in the Drive (#37931).

## Owner Decisions

1. **Site switch**: today's switch (#38089) stays: all of the new site's content, and the folder
   drops out of the saved state as the natural result of the switch (FR-022). This replaces the
   issue's "applies the saved folder path to the new site". Opening the Drive on a different site
   from the saved one still applies the saved folder path (FR-019, FR-020).
2. **Sort in the address**: sort becomes an address param, so links, reloads and Back and Forward
   carry it (FR-009).
3. **Offer row with a shared link**: the offer shows whatever the opening state came from,
   including an address with its own filters: it is an option for the user to continue the flow
   they came from (FR-027).
4. **PR shape**: spec and implementation in one PR.
5. **Reuse what earlier PRs built** (2026-12-18): the saved state is a copy of the address's
   browsing params, restored by writing them into the address. Stale folders and filter values go
   through the address checks from #38089; Login As and refused storage go through the storage
   layer. The first approved version had the Drive check restored values on its own, warn about
   dropped and unreadable values, and keep the seeded defaults out of the saved state; all of that
   is removed. Known result: a user who never picked a language keeps the default language they
   had when they saved, until they change it.
6. **"Show its content" resets the Drive** (2026-12-18): it goes to all of the site's content and
   keeps only that content type as a filter, instead of acting like the type picked alone in the
   filter. Other filters could leave the list empty, and content created next would not show
   (FR-029).
7. **Login As is temporary** (2026-12-18, with the product manager): nothing done during Login
   As is saved or overwrites the administrator's values, which is the storage layer's rule today.
   The one gap was a Drive left open during Sign Out As, which saved the impersonated view over
   the administrator's; the storage layer now guards the switch itself for every per-user entry
   (FR-015). This departs from the intake decision to leave the storage layer unchanged. The
   reload after a switch keeps the current address; the Drive just doesn't save what it opens on
   right after a switch (FR-015a).

## Assumptions

- The handoff lives in per-tab storage, so a content type opened in one tab is offered only in that
  tab, as #37903 does today.
- For planning: the store is at its limit of composed features, and the storage layer's automatic
  store sync follows other tabs live, which FR-018 forbids. Reading once at opening and writing on
  each change through the storage layer, as the remembered view does, meets both.
