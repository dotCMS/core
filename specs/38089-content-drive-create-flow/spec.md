# Feature Specification: Content Drive: smoother create flow, and keep the user's choices on site switch

**Feature Branch**: `issue-38089-content-drive-create-flow`

**Created**: 2026-12-10

**Status**: Draft

**Type**: New Feature

**Input**: User description: "Issue https://github.com/dotCMS/core/issues/38089 (as currently written, including item 6: keep the user's choices on site switch). Keep the spec generic (any content type, not example-anchored)."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Pick a content type and start creating in one click (Priority: P1)

An editor opens the New menu, picks a base type, and the content type picker opens. Today they
select a card and then press Create. With this change, clicking a card opens the create editor for
that content type straight away, in the folder Content Drive is showing.

**Why this priority**: It is the most common way to create content from Content Drive, and the
confirm step adds a click to every creation without protecting against anything: the picker can
still be closed without creating.

**Independent Test**: Open the picker from the New menu, click any card, and check that the create
editor opens for that type with the current folder filled in, and that the picker shows no Create
button.

**Acceptance Scenarios**:

1. **Given** the content type picker is open, **When** the user clicks a content type's card,
   **Then** the picker closes and the create editor opens for that type, with the folder Content
   Drive is showing as the new item's location.
2. **Given** the content type picker is open, **When** the user looks at it, **Then** it has no
   footer: no Create (confirm) button and no Cancel button.
3. **Given** the content type picker is open, **When** the user closes it (the X at its top or
   Escape), **Then** nothing is created and Content Drive stays as it was.
4. **Given** a content type that still opens in the legacy editor, **When** the user clicks its
   card, **Then** the legacy create editor opens for it, the same way as for any other type.

---

### User Story 2 - Switching site keeps what the user chose (Priority: P1)

An editor has narrowed Content Drive (a content type, a status, a search term, a page size, a view)
and changes site. Today Content Drive goes back to the address it was opened with, so every choice
made since is lost. With this change, the choices stay; only what belongs to the old site's content
resets, and Content Drive shows the new site from where it opens by default: all of the site's
content, not a folder.

**Why this priority**: Reported by a customer. Editors working across sites have to rebuild the
same filter after every switch.

**Independent Test**: Pick a content type filter and a search term after opening Content Drive,
open a folder, then switch site: the filter and the term are still applied, and the list shows all
of the new site's content, as when Content Drive is first opened.

**Acceptance Scenarios**:

1. **Given** the user changed any filter (content type, workflow, status, locale, field filters),
   the search term or its scope, Include System Host, the view (list or cards), the sort, the rows
   per page, or expanded or collapsed the folder tree panel after opening Content Drive, **When**
   they switch site, **Then** every one of those choices is still in effect on the new site.
2. **Given** the user is inside a folder, or has System Host selected in the sidebar, **When** they
   switch site, **Then** Content Drive shows all of the new site's content (its default starting
   point), the list starts again at page 1, no list item is selected, and no folder is highlighted
   in the sidebar tree.
3. **Given** a side panel, dialog, menu or picker of Content Drive is open (an item open for
   editing, the New menu, the content type picker, any Content Drive dialog), **When** the user
   switches site, **Then** it is closed.
4. **Given** the user switched site, **When** they look at the address, **Then** it reflects the
   new site's default starting point and the choices kept, so a reload shows the same thing.

---

### User Story 3 - Create the selected content type straight from the toolbar (Priority: P2)

An editor has narrowed Content Drive to a single content type. The toolbar's create button names
that type and opens its create editor directly, without the New menu or the picker.

**Why this priority**: Editors who work one content type at a time create many items in a row;
naming the type also confirms what will be created.

**Independent Test**: Select exactly one content type in the Content Types filter and check the
button's label and that one click opens that type's create editor.

**Acceptance Scenarios**:

1. **Given** exactly one content type is selected in the Content Types filter, **When** the user
   looks at the toolbar, **Then** the create button reads "Create <that type's name>".
2. **Given** exactly one content type is selected, **When** the user clicks that button, **Then**
   the create editor opens for that type in the current folder, without the picker.
3. **Given** no content type, or more than one, is selected, **When** the user looks at the toolbar,
   **Then** the create button keeps its current label ("New") and opens the New menu as today.
4. **Given** exactly one content type is selected, **When** the user looks for the New menu,
   **Then** it is not offered: with a filter applied the list shows no folders, so creating a
   folder or another type from there is not expected. Clearing the filter brings the New menu back.
5. **Given** exactly one content type is selected, **When** the user cannot add content to the
   current location, **Then** the button is disabled with the same rule and tooltip as the New
   button today.
6. **Given** exactly one content type is selected and the user can see it but has no permission to
   create content of it, **When** they look at the toolbar, **Then** the button still reads
   "Create <that type's name>", is disabled, and its tooltip says they cannot create content of
   that type. Creating content of a type means write permission on it, the same rule as the
   server's existing list of content types the user can write to.
7. **Given** the single type was just selected and the permission answer has not arrived, **When**
   the user looks at the button, **Then** it shows that it is loading and cannot be clicked; the
   type's name appears with the answer, since both come from the same request.
8. **Given** the permission check failed, **When** the user looks at the button, **Then** it is
   enabled (the editor or the save refuses if the user really cannot create).

---

### User Story 4 - The New menu only offers what the user can create (Priority: P2)

Permissions are not set on base types; they are set on content types. A base type can still end
up empty for a user: it has no content types at all, or permissions hide every one of them from
that user. Today the New menu lists every base type it offers anyway, and picking an empty one
shows "No content types available to add. Learn how to create a content type.", which reads as
"nothing exists" and points the user at a task they may not be allowed to do. With this change,
the menu lists only the base types where the user can see at least one content type (the same
content types the picker would list), and an empty picker explains both possible causes.

**Why this priority**: It removes a dead end for limited users. It needs a small server addition:
the base type list the server returns today is the same fixed list for every user, so the menu
cannot tell which base types are empty for this user without one request per base type.

**Independent Test**: Remove a limited user's read permission on every content type of one base
type, sign in as that user, open the New menu, and check that the base type is not listed, from
one request to the server.

**Acceptance Scenarios**:

1. **Given** a user who can see content types of some base types only, **When** they open the New
   menu, **Then** of the base types the menu offers today, it lists only those.
2. **Given** a user who can see no content type at all, **When** they open the New menu, **Then**
   "All content types" and the base type entries are not offered.
3. **Given** the server cannot say which base types the user can see (the request fails), **When**
   the user opens the New menu, **Then** it lists the base types it offers today, all of them.
4. **Given** the user opened the New menu and the server has not answered yet, **When** they look at
   it, **Then** it shows a loading entry that cannot be clicked in place of the base types, and its
   other entries (such as Folder) can already be used.
5. **Given** the picker opened from the New menu (All content types or any base type) finds no
   content type and no search term is typed,
   **When** it shows its empty state, **Then** the message names both causes (no content types of
   this kind, or no permission to use them) and does not offer the "Learn how to create a content
   type" link.
6. **Given** a search term in the picker matches nothing, **When** it shows its empty state,
   **Then** it keeps "No results found".
7. **Given** the page editor's own palette shows an empty state, **When** it does, **Then** its
   wording is unchanged by this feature.
8. **Given** a user who can see content types of exactly one base type the menu offers, **When**
   they open the New menu, **Then** it lists that base type and Folder, without "All content
   types", which would open the same list.
9. **Given** the New menu would offer a single entry (Folder alone, or on System Host a single base
   type), **When** the user looks at the toolbar, **Then** the button reads "New <entry>" (such as
   "New Folder") and clicking it does what that entry does, without opening the menu.

---

### User Story 5 - Tell the user where new content was saved (Priority: P3)

The picker lists content types from every site. Where a new item is saved depends on whether its
type lets the user choose a location: if it does, the item goes into the folder being browsed; if
not, it goes to the content type's own site and folder, outside the current view. With this
change, the user is told where such an item went.

**Why this priority**: The item is not lost, but without a message it looks as if the save did
nothing.

**Independent Test**: While browsing a folder, create an item of a content type that belongs to
another site and has no location field, and check that a message names the site and folder it was
saved to.

**Acceptance Scenarios**:

1. **Given** a new item created from Content Drive is saved for the first time outside the
   location being browsed, **When** the save completes, **Then** the user sees a message naming
   the site and folder it was saved to, taken from the saved item itself (a site's root reads as
   the site's root, not as an empty folder name).
2. **Given** an item is saved in the site and folder being browsed, **When** the save completes,
   **Then** no extra message is shown, whether or not the active filters list it.
3. **Given** an item is saved on System Host, **When** the save completes, **Then** no message is
   shown only if the view lists it: System Host is being browsed, or all of a site's content is
   being browsed with Include System Host on. From a folder or a site's root the view never lists
   System Host content, so the message is shown.
4. **Given** the message is shown, **When** the user reads it, **Then** it names the site and
   folder as text, with no link to them.
5. **Given** the user is browsing all of a site's content, **When** a new item is saved in any
   folder of that site, **Then** no message is shown, since that view covers the whole site.
6. **Given** a later save of the same item, an item created from inside a relationship field, or a
   new page (which opens in the page editor instead, User Story 6), **When** the save completes,
   **Then** no message is shown.
7. **Given** the folder the item was saved to cannot be named, **When** the message is shown,
   **Then** it names the site only.

---

### User Story 6 - New pages open in the page editor (Priority: P3)

An editor creates a page from Content Drive in the new content editor. After saving it, they land
in the page editor on that page, which is where a new page is built. The legacy editor already
does this today; the new editor leaves the user in Content Drive.

**Why this priority**: A new page is empty; staying in Content Drive adds a step every time.

**Independent Test**: Create a page from Content Drive, save it, and check that the page editor
opens on it.

**Acceptance Scenarios**:

1. **Given** a new page is being created from Content Drive in the new content editor, **When** the
   user saves it for the first time, **Then** the edit panel closes and the page editor opens on
   that page, in the language it was saved in.
2. **Given** a new page is being created in the legacy editor, **When** the user saves it, **Then**
   the page editor opens on it, as it does today.
3. **Given** a new item of any other base type is saved, **When** the save completes, **Then**
   Content Drive behaves as it does today, apart from the saved-location message (User Story 5),
   which pages never get.

### Edge Cases

- The selected content type is renamed while selected: the toolbar button shows the current name
  once the filter's type data reloads.
- The selected content type's name has not loaded yet: the button keeps "New" and opens the New
  menu until a name is known.
- The address names a filter value that does not exist (a content type, base type, language,
  workflow scheme or field): Content Drive drops it from the filters and the address (FR-008c),
  and the toolbar follows the filters left.
- The address names a folder that does not exist on the site: Content Drive opens all of the site's
  content instead, says the folder was not found, and drops the folder from the address (FR-008b).
- The single selected content type is a page type: its button creates a page, and saving opens the
  page editor (User Story 6).
- An item is open for editing with unsaved changes when the site changes: it closes the same way as
  when the user closes it, so any unsaved-changes prompt that closing shows still appears. If the
  user chooses to keep editing, the item stays open, and Content Drive behind it already shows the
  new site.
- The user switches to a site where the selected content type has no content: the filter stays and
  the list shows its normal empty state.
- The user switches site twice quickly: the last site wins, with the choices still kept.
- The user switches site while the New menu or the picker is open: it closes (User Story 2).
- The user switches site while the New menu is waiting for the server's answer: the menu closes and
  the answer is not used.

## Requirements *(mandatory)*

### Functional Requirements

**Picker: create on click**

- **FR-001**: Clicking a content type's card in Content Drive's picker MUST close the picker and
  open the create editor for that type, with the folder Content Drive is showing as the location.
  The picker does not check create permission: if the user can see a type but cannot create content
  of it, the editor or the save refuses, as today.
- **FR-002**: The picker MUST NOT have a footer: no Create (confirm) button and no Cancel button.
- **FR-003**: The picker MUST still close without creating anything, from the X at its top or
  Escape.
- **FR-004**: FR-001 MUST hold for content types that open in the legacy editor.

**Site switch**

- **FR-005**: On a site change, Content Drive MUST keep the filters (content type, workflow,
  status, locale, field filters), the search term and its scope, Include System Host, the view
  (list or cards), the sort, the rows per page and whether the folder tree panel is expanded or
  collapsed.
- **FR-006**: On a site change, Content Drive MUST show the new site from its default starting point
  (all of the site's content, as when Content Drive is first opened), whether the user was in a
  folder or had System Host selected; it MUST start the list at page 1, clear the selected list
  items and clear the folder highlighted in the sidebar tree.
- **FR-007**: On a site change, Content Drive MUST close any open side panel, dialog, menu or picker
  of its own, through the same path as the user closing it; an item with unsaved changes stays
  open only if the user chooses to keep editing when asked.
- **FR-008**: After a site change, the address MUST describe the new state, so a reload shows the
  same list.
- **FR-008a**: Opening Content Drive, including the moment the user's site first finishes loading,
  MUST keep applying the opening address (its filters, folder and the remembered content type) as
  today. Only a later change of the site itself (a different site, not a reload of the same one)
  counts as a site switch. A site switch MUST replace the current browser history entry rather
  than add one; otherwise Back and Forward MUST behave as today.
- **FR-008b**: When the server answers that the folder Content Drive is showing does not exist on
  the site (as from an address naming a folder that is not there), Content Drive MUST NOT show the
  search error and its "Try again". It MUST show all of the site's content instead, tell the user
  the folder was not found, and take the folder out of the address, replacing the current browser
  history entry. Any other search failure MUST keep showing the search error.
- **FR-008c**: When Content Drive opens from an address, every filter value in it that does not
  exist MUST be dropped from the filters and the address, replacing the current browser history
  entry: a content type the server says does not exist, a base type, language, workflow scheme,
  status, search scope or shared assets value that is not one Content Drive knows, and a field
  filter on a field the content type does not have. A filter left with no value MUST be dropped
  whole. A value that could not be checked (the server failed to answer for another reason) MUST
  stay. The listing MUST NOT be searched with a value that is still being checked: the first search
  waits for the checks, and a failed check MUST NOT hold it. Each content type MUST be asked about
  once, and that one answer MUST serve every part of the toolbar that needs the type.

**Toolbar: Create <type>**

- **FR-009**: With exactly one content type selected in the Content Types filter, the toolbar's
  create button MUST read "Create <type name>" and open that type's create editor in the current
  folder, without the picker. In that mode the New menu is not offered, and the button MUST keep
  the New button's enabled and disabled rules. It MUST also be disabled, with a tooltip saying so,
  when the user has no write permission on that type. That permission is checked when the type
  becomes the single selection, not again on a site switch (content types are not site-scoped).
  While the answer is pending the button MUST show that it is loading and MUST NOT be clickable;
  if the check fails, the button is enabled. When the location also
  refuses new content, the location's reason and tooltip win.
- **FR-010**: With none or more than one selected, or while the selected type's name is not known,
  the button MUST keep its current label ("New") and behavior.

**New menu: only usable base types**

- **FR-011**: The server MUST answer, in one request, which base types the current user can see at
  least one non-system content type of (read permission on the content type): the set the picker
  would list for them. The answer covers every base type, including ones the New menu does not
  offer (such as forms).
- **FR-012**: That answer MUST respect the user's permissions; an admin gets every base type that
  has at least one non-system content type; an anonymous request MUST be rejected.
- **FR-013**: The toolbar MUST ask when Content Drive opens and again on each site switch, and
  the New menu MUST use that answer rather than ask each time it opens. Of the base types it offers
  today, the menu MUST list only those in the answer; base types in the answer that the menu does
  not offer (such as forms) stay out on purpose. "All content types" MUST be hidden when no
  offered base type is in the answer, and when only one is, since it would open the same list. Until the answer arrives, the
  menu MUST show that the base types are loading, and its other entries MUST be usable. If the
  answer leaves the menu with nothing to offer (for example while System Host is browsed, where
  Folder is not offered), the New button MUST be disabled, with a tooltip saying there is nothing
  the user can create here. A menu already open when that answer arrives MUST show it as a single
  disabled entry instead. When the location also refuses new items, its own reason wins.
- **FR-013a**: When the answer leaves the New menu with exactly one entry the user can use (Folder
  alone, or on System Host a single base type), the button MUST read "New <that entry's label>"
  and run that entry on click instead of opening the menu. Until the answer arrives, after it
  fails, or with a selected type (FR-009), the button keeps its other labels and behavior. It keeps
  the New button's enabled and disabled rules.
- **FR-014**: If the request fails, the New menu MUST list all the base types it offers today.
- **FR-015**: An empty picker opened from any New menu entry (All content types or a base type)
  with no search term MUST show a Content Drive message naming both causes (none of this kind, or
  no permission), without the "Learn how to create a content type" link; an empty search result
  MUST keep "No results found".
- **FR-016**: The page editor's palette MUST keep its current empty-state wording.

**Where new content was saved**

- **FR-017**: When an item created from Content Drive in the new content editor is saved outside
  the location being browsed, Content Drive MUST tell the user the site and folder it was saved
  to, using the saved item's own site and folder; if the folder cannot be named, the message MUST
  name the site only.
- **FR-018**: Whether the message shows MUST depend on location only, whatever the active filters.
  It MUST NOT show for an item saved in the folder being browsed, anywhere on the site while all of
  its content is browsed, or on System Host while the view lists System Host content (System Host
  browsed, or all site content with Include System Host on). Only the first save of a new item
  (the save that creates it) counts; later saves of it, items created from inside a relationship
  field, and new pages MUST NOT produce it.
- **FR-019**: The message MUST name the site and folder as text and MUST NOT carry a link to
  them.

**Pages open in the page editor**

- **FR-020**: The first save of a new page created from Content Drive in the new content editor
  MUST close the edit panel and take the user to the page editor on that page, in the language it
  was saved in. This applies when the editor was opened from Content Drive; other places that
  open the new content editor keep their behavior. The legacy editor already does this and MUST
  keep doing it.
- **FR-021**: Other base types MUST keep the current after-save behavior, apart from the message in
  FR-017.

### Key Entities

- **Base type**: The kind of a content type (content, page, file, widget, and the rest); the New
  menu offers one entry for each base type in its current list, which does not include every base
  type.
- **Usable base types**: For one user, the base types with at least one non-system content type
  they have read permission on. "Use" in the UI copy means the same thing.
- **Content Drive choices**: What the user picked in Content Drive (filters, search and scope,
  Include System Host, view (list or cards), sort, page size, whether the tree panel is expanded),
  as opposed to where they are (site, folder or System Host, page, selection).

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Creating an item of a chosen type from the New menu takes three clicks (menu, base
  type, card) instead of today's four, and one click from the toolbar when a single type is
  selected.
- **SC-002**: After a site switch, 100% of the choices listed in FR-005 are still applied, and the
  list shows the new site from its default starting point.
- **SC-003**: A user with no permission on any content type of a base type never sees that base
  type in the New menu.
- **SC-004**: Opening the New menu costs one request to the server, whatever the number of base
  types.
- **SC-005**: Every first save of a new item from the new content editor, opened from Content
  Drive, that lands outside the location being browsed is followed by a message naming its site
  and folder.
- **SC-006**: Saving a new page from Content Drive lands in the page editor on that page every time.

## Legacy Considerations *(dotCMS-specific — mandatory)*

- **Existing behavior touched**: Content Drive's New menu, content type picker, toolbar and site
  handling (all in the newer admin UI); the shared content type list that the page editor's palette
  also uses; a new read-only server endpoint next to the existing content type endpoints.
- **Backward-compatibility expectations**: Existing content type endpoints keep their responses.
  The page editor's palette keeps its wording and its select-then-add behavior. Content created
  from Content Drive lands in the same place it does today; only the messages and navigation
  around it change. Opening Content Drive from a link still applies that link's filters.
- **Known related decisions**: The picker lists content types from every site and does not filter
  by site, because a type with a location field saves into the browsed folder whatever site the
  type belongs to (decided on the issue). Where an item without that field is saved is the
  server's existing behavior and is not changed here. The view type is already kept across site
  changes; this extends the same rule to every choice.

## Assumptions

- The saved-location message (User Story 5) covers items saved from the new content editor only.
  Items created in the legacy editor get no message, since that editor is close to being
  deprecated.
- If the picker's list fails to load, it shows the same empty-state message as an empty list
  (FR-015); the shared list reports a failure as empty, and changing that is out of scope.
- The picker's empty-state centering, first listed in the issue, was fixed separately and is out of
  scope.
- Content types are not scoped to a site for the purpose of Content Drive's filters, so a content
  type filter stays meaningful on any site.
- The picker checks permission on the content type, not on the site an item will be saved to; the
  limitations the issue lists for unusual permission setups are accepted and not handled here.
- "Exactly one content type selected" means one value in the Content Types filter, whatever base
  type it belongs to, including types the picker does not list (such as a form or a system type
  selected through the address). Those are not special-cased: the button names them and follows
  the same permission rule.
- Switching site from anywhere that changes the current site (the site selector, or another part
  of the admin) counts as a site change for User Story 2.
