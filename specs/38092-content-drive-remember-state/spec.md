# Feature Specification: Content Drive remembers the last search, filters, folder and view per user

**Feature Branch**: `issue-38092-content-drive-remember-state`

**Created**: 2026-12-17

**Status**: Draft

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
- **Saved state**: what this feature keeps in the browser for the signed-in user and one screen:
  the search term and its scope, every filter the address can carry (content type, base type,
  language, status, workflow, field filters and the rest), the folder, the sort and the folder
  tree toggle (the user's own expand or collapse).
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
   seeds (as today, the default language).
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
   no filters (the Drive's seeded defaults are not saved, FR-011a), and the folder is still saved.
3. **Given** two users sign in one after the other on the same browser, **When** each opens Content
   Drive, **Then** each gets their own saved state.
4. **Given** two screens with different portlet ids show the Drive, **When** the user changes the
   state on one, **Then** the other's saved state is unchanged (unit test; no second screen shows
   the Drive until #37931 ships).
5. **Given** a side panel opened on a narrow window and the folder tree collapsed on its own,
   **When** the saved state is read next, **Then** it holds the user's last own toggle. The
   automatic collapse only lasts while the panel is open, so it is never saved (FR-008).

---

### User Story 4 - Sites and folders that are not there (Priority: P2)

The saved state never carries a site: the site selector owns it. The saved folder is applied to
whatever site the Drive opens on. A folder that doesn't exist there, or that the user can't read,
gives way to all of the site's content.

**Why this priority**: A saved folder from one site must never break the Drive on another.

**Independent Test**: Save a state with a folder that exists only on site A. Switch the site
selector to site B somewhere outside the Drive, then open Content Drive: it shows all of site B's
content with the same filters and a warning that the saved folder was dropped, and no folder is
saved.

**Acceptance Scenarios**:

1. **Given** a saved folder, **When** the Drive opens on a site where that folder exists and the
   user can read it, **Then** the Drive opens that folder on the current site.
2. **Given** a saved folder, **When** the Drive opens on a site where that folder does not exist,
   **Then** the Drive shows all of the site's content with the saved filters, shows the dropped
   values warning naming the folder (FR-025c), shows no error, and saves no folder.
3. **Given** a saved folder, **When** the Drive opens on a site where the user can't read that
   folder, **Then** the same happens as in scenario 2.
4. **Given** the Drive is open in a folder, **When** the user switches site with the site selector,
   **Then** the Drive behaves as today: it keeps the filters, search, sort and view, and shows all
   of the new site's content; the saved state then holds no folder, the natural result of the
   switch. *(Owner decision: this replaces the issue's "applies the saved folder path to the new
   site".)*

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
2. **Given** the offer row is shown, **When** the user clicks its link, **Then** the Drive does
   exactly what picking that one type alone in the Content Type filter does today: the type
   selection (content types and base types together) becomes that one content type, so any base
   type filter is cleared; the filters that depend on the selected types follow the existing rules
   (field filters of another type are cleared, workflow values are checked against the new type's
   schemes); every other filter (search, scope, language, status, folder) stays; the address
   reflects it, it is saved, and the row goes away.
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

### User Story 6 - Saved values that no longer apply (Priority: P3)

Content types get deleted, languages removed, permissions change, and saved data can be damaged.
None of that may break the Drive.

**Why this priority**: Robustness. Rare, but a Drive that won't open is worse than one that
forgets.

**Independent Test**: Save a state filtered to two content types, delete one of them, and open
the Drive: only the deleted type is dropped, the other type and every other filter are kept, and a
warning names what was dropped. Break one field of the saved state by hand (for example a number
where the search term goes): only that field is dropped, the rest restores, and the warning names
it. Replace one screen's saved state with a value that isn't an object: the Drive opens on the
default view with a warning that the last view couldn't be restored. Write text that isn't JSON
into the key: the Drive opens on the default view with no warning. Either way the saved state then
holds the default view.

**Acceptance Scenarios**:

1. **Given** a saved content type that no longer exists or that the user can't read, a saved
   language that was removed, or a saved workflow value whose scheme is no longer offered,
   **When** the saved state is restored, **Then** only that value is dropped (a filter with other
   values keeps them), the rest is restored, and the dropped values warning names it (FR-025c).
2. **Given** saved state that can't be read as a whole, **When** the Drive opens with an address
   without state, **Then** it opens on the default view and the unreadable value is gone from
   storage: the saved state now holds the default view. The warning that the last view couldn't be
   restored shows when the value was in the storage layer's format but held the wrong content; text
   that isn't JSON, or JSON outside that format, opens silently (FR-025).
3. **Given** the browser refuses to store anything (storage blocked or full), **When** the user
   uses Content Drive, **Then** nothing fails; the state lasts only until the page is reloaded,
   because the storage layer keeps it in memory for that page load, and after a reload the Drive
   opens on the default view.
4. **Given** a saved state for the screen in which some fields have the wrong type or mean nothing
   (a number as the search term, an unknown filter key, a filter value of the wrong type, a content
   type, language or folder that does not exist, a sort on anything but a fixed sortable column),
   **When** it is restored, **Then** only those values are dropped (a dropped sort goes back to the
   default sort), the rest is restored, the dropped values warning names them, and the saved state
   then holds the cleaned result.

---

### User Story 7 - Login As leaves the administrator's state alone (Priority: P3)

During Login As, the administrator works as another user. Nothing they do there may change their
own saved state or create one for the impersonated user.

**Why this priority**: Matches how every other per-user browser setting already behaves.

**Independent Test**: As an administrator, save a state. Log in as another user, change the Drive's
state, and end Login As. The administrator's Drive opens on their own saved state, unchanged.

**Acceptance Scenarios**:

1. **Given** an administrator starts Login As, **When** they first open Content Drive with an
   address without state, **Then** the Drive restores the administrator's own saved state, and
   every restored value goes through the same checks as on any restore (User Story 6), with the
   impersonated user's permissions.
2. **Given** an administrator is logged in as another user, **When** they change the state,
   **Then** nothing is written to the browser's storage, for either user. Reopening the Drive in
   the same Login As session restores the last state set during it, because the storage layer
   keeps it in memory until Login As ends or the page reloads; after a reload during Login As the
   Drive restores the administrator's stored state again (scenario 1).
3. **Given** Login As ends, **When** the administrator opens Content Drive, **Then** it restores
   their saved state exactly as it was before Login As.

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

## Requirements *(mandatory)*

### Functional Requirements

**Opening order**

- **FR-001**: When Content Drive opens with an address with state, the Drive MUST use the address
  and ignore the saved state for that visit.
- **FR-002**: When the address has no state and a readable saved state exists for the user and the
  screen, the Drive MUST restore it and write the restored folder, filters and sort into the address,
  replacing the current history entry (no new Back step).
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

- **FR-007**: The saved state MUST hold the search term, its scope, every filter the address can
  carry, the folder, the sort and the folder tree toggle.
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
  state the Drive opened with, Back or Forward, a site switch, a dropped value). The view is saved
  only by the view switcher, as today: an address's view and a tool's default view never change
  the remembered view.
- **FR-011**: Clearing all filters MUST leave the saved state with no filters, and MUST keep the
  saved folder.
- **FR-011a**: The saved filters MUST NOT hold the values the Drive seeds on its own: a language
  filter that is exactly the current default language, and the shared assets toggle at its default.
  On restore the Drive seeds them again from the current defaults, as it does for an empty address,
  so a change of the default language reaches users who never chose a language. A user who picked
  only the default language by hand is treated the same way (the two can't be told apart). The
  default language is known only after its request answers, so the Drive MUST NOT save until that
  request has answered or failed; changes made before then are saved once it does. When it failed,
  the language filter is saved as it is.
- **FR-012**: Opening or closing an edit panel or a folder dialog, changing the page or the rows
  per page, and selecting items MUST NOT change the saved state.

**Per user, per screen, storage**

- **FR-013**: The saved state MUST be kept per signed-in user, in the browser's persistent storage,
  declared in the application's single registry of browser storage entries next to Content
  Drive's existing entries, and read and written only through the application's browser storage
  layer (no direct storage access).
- **FR-014**: The saved state MUST be kept per screen, keyed by portlet id the same way the
  remembered view is.
- **FR-015**: During Login As, the Drive MUST rely on the browser storage layer's existing rule and
  add no handling of its own: per-user reads start from the administrator's own saved values, a
  change is kept only in memory until Login As ends or the page reloads, and nothing is written
  or removed.
- **FR-016**: Logging out MUST NOT remove the saved state.
- **FR-017**: When the browser refuses to store, the Drive MUST NOT fail; what the storage layer
  keeps in memory for the page load is what it restores until the page is reloaded.
- **FR-018**: A change made in one tab MUST NOT change what another open tab shows. The saved state
  is read once when the Drive opens and written on each change; it is not followed live.

**Site and folder**

- **FR-019**: The saved folder MUST be applied to the site the site selector has when the Drive
  opens. The saved state MUST NOT change which site the Drive opens on.
- **FR-020**: When the first search for a restored folder answers not found (the folder doesn't
  exist on that site) or forbidden (the user can't read it; the server's folder lookup refuses an
  unreadable folder and that refusal reaches the search as a 403), the Drive MUST show all of the
  site's content with the restored filters, show the dropped values warning naming the folder
  (FR-025c) and no error, and save no folder.
  This is new handling, and only for that first search: once it answered, the folder is treated
  like any other, so a later not found shows today's warning and a later forbidden today's error
  row (FR-021).
- **FR-021**: A folder named by the address MUST keep today's behavior: a missing one shows all of
  the site's content with the "folder not found" warning; one the user can't read shows the search
  error row with Retry.
- **FR-022**: Switching site while the Drive is open MUST keep today's behavior (filters, search,
  sort and view kept; all of the new site's content shown), and the saved state follows it
  (FR-010). *(Departs from the issue's Site criterion by owner decision; Owner Decisions 1.)*

**Stale or corrupt saved state**

- **FR-023**: Restored filter values MUST go through the same checks as address values: a content
  type that no longer exists, a language that is not offered, and a workflow value whose scheme is
  not offered are dropped. Only the bad value is dropped: a filter keeps its other values, and the
  other filters stay.
- **FR-024**: A content type check that answers forbidden (the user can't read the type) MUST drop
  that type the same way a not-found answer does, for any source of the filter (the address, the
  saved state or Back and Forward). Today such a type stays in the filter while the server leaves
  it out of the query. This is the only new permission handling; a check that fails for any other
  reason keeps today's behavior.
- **FR-025**: Saved state that can't be read as a whole MUST be treated as no saved state (FR-003)
  and MUST be cleared (FR-025b). Two kinds exist, told apart by what the Drive can see through the
  storage layer (owner decision):
  - **Seen by the Drive**: the stored value is in the storage layer's format, but what it holds is
    not an object of saved states by screen, or one screen's saved state is not an object. The
    Drive MUST show the warning "Your last Content Drive view couldn't be restored." For one
    screen's state, only that screen resets; other screens keep theirs.
  - **Not seen by the Drive**: text that isn't JSON, JSON outside the storage layer's format, or
    another version. The storage layer returns the default for these exactly as for nothing
    stored, so the Drive opens on the default view with no warning, and the value is overwritten
    on that visit (FR-025b).

  The entry's check (the one the storage layer runs on read) MUST NOT reject the "seen" cases: it
  hands them to the Drive marked as unreadable, so the storage layer neither deletes them nor
  returns the default, and the Drive shows the warning and overwrites them (FR-025b).
- **FR-025a**: Inside a screen's saved state, each field is judged on its own: the search term, the
  scope, each filter key and each of its values, the folder, the sort and the tree toggle. A field
  of the wrong type, an unknown filter key, or a value the address checks would drop (FR-023) is
  dropped alone; everything else restores. A known filter key is one the Drive's filter decoding
  knows, or a field filter key (the `us.` prefix). This is stricter than the address, which keeps
  unknown keys today: a saved unknown key is dropped and reported (FR-025c), an address one is
  kept as today. A dropped sort goes back to the default sort. The sort is
  kept only when its field is one of the list's fixed sortable columns (title, language, content
  type, modified by, modified date) and its order is ascending or descending, judged at once
  without waiting for any request. A sort on anything else (a content type's own list field) is
  never saved: while it shows, the saved sort is the default sort (FR-010 saves the default in its
  place), so it is not restored and, never having been saved, is never reported as dropped. Known
  limit: such a sort lasts for the visit, and in the address, but the saved view does not bring it
  back. A saved sort outside the fixed columns can then only come from damaged data, and is
  dropped and reported (FR-025c). The storage layer's check for this entry MUST accept a screen's
  state with bad fields, so that the storage layer never deletes a whole state for one bad field.
- **FR-025b**: The cleaned result MUST be saved, and the state the Drive shows after opening MUST be
  saved even when it is the default view, so whatever unreadable value was stored is replaced at
  once, including what the storage layer returns as the default without deleting (text that isn't
  JSON, JSON outside its format). No change to the storage layer is needed. Exception: during Login
  As, or when the browser refuses writes, the Drive writes nothing (FR-015, FR-017); the bad value
  is replaced on the next visit that can write. A value the storage layer's own read rejects
  (wrong version, or failing the check) is deleted by that read in every case, Login As included,
  as it is today.
- **FR-025c**: Every value dropped from a restored saved state MUST be reported in a warning message:
  "Some of your last view couldn't be restored and was removed: {values}.", where {values} names
  each dropped value as the user would recognize it (the content type, language or folder as it
  was saved, "the search term", "the sort", or the filter's name). A value from the saved state is
  reported when its first check answers and drops it: the values the Drive judges at once (FR-025a)
  are reported together in one message when it opens; a value whose check needs a request (a
  content type, a language, a workflow value, the folder's first search) is reported in its own
  message when that request answers. After its first check, a value is like any other: dropping it
  later, and dropping any value the user picked or the address carried, keeps today's behavior.
  The seeded defaults the Drive drops on save (FR-011a) are not reported.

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
- **FR-029**: Clicking the link MUST do what picking that type alone in the Content Type filter
  does today (User Story 5, scenario 2), update the address, save it (FR-010), and remove the row.
- **FR-030**: Closing the row MUST remove it without changing anything else. A handoff shows its
  row at most once.

### Key Entities

- **Saved state**: per user and per screen. Holds the filters in the shape the Drive decodes an
  address's filters into (a single value for single-value keys such as the search term and scope, a
  list for multi-value keys), the folder path as the
  address writes it, the sort and the folder tree toggle. Missing or unreadable as a whole means
  "nothing saved"; bad fields inside are dropped one by one (FR-025a).
- **Remembered view** (exists today): per user and per screen; unchanged by this feature.
- **Content type handoff**: one-time, per browser tab. Holds the variable of the last content type
  opened in the editor. Read once by Content Drive's own screen.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A user who leaves Content Drive with any state gets it back with zero extra clicks
  when they open it again from the menu, in a new tab, after a browser restart, or after logging
  out and back in.
- **SC-002**: Every Content Drive address with state opens exactly as it does today, whatever is
  saved (except that a content type the user can't read is now dropped from the filter, FR-024).
- **SC-003**: Two users on the same browser never see each other's saved state, and an
  administrator's stored state is the same before and after a Login As session (except a stored
  value the storage layer's own read rejects and deletes, FR-025b).
- **SC-004**: No saved value (deleted type, removed language, missing or unreadable folder, corrupt
  data, storage refused) stops Content Drive from opening or shows an error.
- **SC-005**: After the Content Types editor, the user reaches that type's content in Content Drive
  with one click, without losing the view they had.

## Legacy Considerations *(dotCMS-specific, mandatory)*

- **Existing behavior touched**: Content Drive's opening logic and address handling, Back and
  Forward, the content type check (a forbidden answer now drops the type), the remembered view per
  screen (#37930, unchanged), and the content type handoff from the Content Types editor (#37903),
  which changes from an automatic filter to an offer.
- **Backward-compatibility expectations**: Every Content Drive address that works today opens the
  same way, except FR-024. Back, Forward and the site switch behave as today, plus the new `sort`
  address param (FR-009): an address without it opens on the default sort, as today, so old links
  keep working. The remembered view
  keeps its stored values. Logout cleanup is unchanged. The old #37903 session key is ignored; the
  storage layer's startup sweep does not remove it, because it has no `dotcms:` prefix.
- **Known related decisions**: the browser storage guide (`docs/frontend/BROWSER_STORAGE.md`):
  every entry is declared in the single registry, per-user entries follow the Login As rule,
  one-time values are handoffs read once. The address stays the source of truth while the user is
  in the Drive (#38089 site switch, #37759 dialog params, #37930 view). Custom tools in the Drive
  (#37931) are not built yet; FR-008 and FR-014 prepare for them. Frontend only; no backend change.

## Out of Scope

- Pagination and rows per page, selection, open panels and dialogs, the automatic tree collapse and
  the site (FR-008).
- Any change to the browser storage layer itself.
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

## Assumptions

- A restored folder that turns out to be missing or unreadable is reported with the dropped values
  warning (FR-025c); an address folder keeps today's messages (FR-021).
- The handoff lives in per-tab storage, so a content type opened in one tab is offered only in that
  tab, as #37903 does today.
- For planning: the store is at its limit of composed features, and the storage layer's automatic
  store sync follows other tabs live, which FR-018 forbids. Reading once at opening and writing on
  each change through the storage layer, as the remembered view does, meets both.
