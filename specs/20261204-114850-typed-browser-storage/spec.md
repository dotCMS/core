# Feature Specification: Typed browser storage for core-web, adopted by the UVE palette

**Feature Branch**: `issue-38880-typed-browser-storage` (issue #38880)

**Created**: 2026-12-04

**Status**: Draft

**Type**: New Feature

**Input**: User description: "Typed browser storage for core-web (dot-storage), with the Universal Visual Editor (UVE) as the only feature moved onto it in this change. Build the infrastructure once so other developers can move their own portlets and settings onto it later, one feature per PR." Source proposal: "Proposal: typed browser storage for core-web" (Freddy Montes, 2026-10-23), amended by the decisions recorded in Assumptions.

## User Scenarios & Testing *(mandatory)*

There are two kinds of users. **Editors** use the UVE palette and expect their choices to stay. **Developers** of dotCMS's admin UI will move the rest of the product's saved settings onto this storage after this change ships. User Stories 1–3 are for editors; 4–6 are for developers.

### User Story 1 - The UVE palette remembers my choices (Priority: P1)

An editor opens a page in the Universal Visual Editor and changes how the palette looks: grid or list view, the sort order, and which content types are favorites. They reload the page, open another page, or come back the next day in the same browser, and the palette looks the way they left it.

**Why this priority**: This is the one place in the product that uses the new storage in this change. If it doesn't work, the change has nothing to show.

**Independent Test**: Change the view, sort and favorites in the palette, reload the browser, and check that all three are kept. Delete the stored values and check that the palette falls back to the defaults (grid view, the default sort, no favorites).

**Acceptance Scenarios**:

1. **Given** an editor whose palette is in grid view, **When** they switch to list view and reload, **Then** the palette opens in list view.
2. **Given** an editor who changed the sort order, **When** they reload or open another page in the editor, **Then** the palette uses that sort order.
3. **Given** an editor who added a content type to favorites, **When** they reload, **Then** that content type is still a favorite. **When** they remove it and reload, **Then** it is no longer a favorite.
4. **Given** an editor who has never changed the palette in this browser, **When** they open the editor, **Then** the palette shows grid view, the default sort and no favorites. Values saved under the old pre-change storage names are not read.
5. **Given** an editor with the editor open in two browser tabs, **When** they change the palette view in one tab, **Then** the other tab shows the new view without a reload.

---

### User Story 2 - My palette choices are mine, not the next person's (Priority: P1)

Two people use dotCMS from the same browser, for example on a shared workstation. Each one's palette view, sort and favorites belong to them. One person's changes don't show up for the other.

**Why this priority**: Today these values are shared by everyone who uses the browser. That leaks one user's choices to another, including the list of content types they work with.

**Independent Test**: Sign in as user A and change the palette. Sign out, sign in as user B in the same browser, and check that B sees the defaults. Sign back in as A and check that A's choices are still there.

**Acceptance Scenarios**:

1. **Given** user A saved list view and two favorites, **When** user B signs in on the same browser, **Then** B sees grid view and no favorites.
2. **Given** user B changes the sort, **When** user A signs back in, **Then** A sees A's own sort, not B's.
3. **Given** the page has loaded but the signed-in user is not known yet, **When** the palette reads its saved values, **Then** it shows the defaults, and once the user is known it shows that user's saved values.

---

### User Story 3 - Login As never changes the admin's saved choices (Priority: P1)

An administrator uses Login As to see the product as another user. While impersonating, the palette shows the administrator's own saved view, sort and favorites. Anything they change works on screen for that session but is never saved, so it doesn't change the administrator's saved choices or the impersonated user's.

**Why this priority**: Login As is used to check another user's experience. It must leave no trace in anyone's saved choices.

**Independent Test**: As an admin, save list view. Log in as another user and confirm the palette shows list view. Switch to grid view and confirm the screen changes. Reload or end Login As, and confirm the admin's saved value is still list view and the impersonated user's saved values haven't changed.

**Acceptance Scenarios**:

1. **Given** an admin who saved list view, **When** they log in as user C, **Then** the palette shows list view (the admin's choice, not C's).
2. **Given** an admin logged in as user C, **When** they change the view, sort or favorites, **Then** the palette shows the change immediately, **And** nothing is written to storage.
3. **Given** an admin who made changes while logged in as C, **When** they reload or end Login As, **Then** the admin's saved values are what they were before Login As started, **And** C's saved values are unchanged.
4. **Given** an admin logged in as user C, **When** another screen passes a one-time value to the next screen, or the app stores data it can fetch again, **Then** those shared values are still saved normally.

---

### User Story 4 - Developers declare a stored value once and get a typed, safe value back (Priority: P2)

A developer moving a screen onto the new storage adds one entry to a single central list (the registry). The entry declares the kind of value, its default, and how to check a stored value. In return they get a value whose type comes from the default. The app never crashes or misbehaves because of what's in browser storage.

**Why this priority**: This is what lets the rest of the product move over one feature per PR without each developer handling storage problems themselves.

**Independent Test**: Unit tests declare entries of each kind, write corrupt, wrong-shaped, outdated and missing values directly into browser storage, and make storage unavailable or full. Every read returns the default, and no call throws.

**Acceptance Scenarios**:

1. **Given** an entry whose stored value is not valid data, **When** it is read, **Then** the default is returned and nothing throws.
2. **Given** an entry whose stored value fails the entry's check (for example, `"tiles"` for a value that must be `"grid"` or `"list"`), **When** it is read, **Then** the default is returned.
3. **Given** an entry whose version was increased after values were saved, **When** an older saved value is read, **Then** it is discarded and the default is returned.
4. **Given** browser storage is blocked or unavailable, **When** an entry is read or written, **Then** reads return the default, writes are skipped, and nothing throws.
5. **Given** an entry whose value is not a plain true/false, number or text, **When** a developer declares it without a check, **Then** the declaration is rejected at build time.

---

### User Story 5 - Each kind of stored value behaves the way its purpose needs (Priority: P2)

Developers pick one of five kinds for each entry. The kind decides where the value lives, whether it is per user or shared, and what happens when storage is full.

| Kind | For | Lives in | Per user or shared | When storage is full |
|------|-----|----------|--------------------|----------------------|
| Preference | Choices the user expects to stay (layout, view modes, collapsed panels, dismissed banners) | Long-lived storage | Per user | Never removed |
| History | Recent items (recent queries, last folder, run history), with an optional maximum count | Long-lived storage | Per user | Oldest removed first |
| Cache | Data the app can fetch again (for example, translated UI messages) | Long-lived storage | Shared | Removed first |
| Handoff | A one-time value one screen passes to the next | Tab-only storage | Shared | Removed; also deleted as soon as it is read |
| Contract | A stored value that older parts of the product (JSP pages, dotcms-js) also read, under a fixed name | As declared | Shared | Never removed |

The default location and sharing for any entry can be overridden when it is declared.

**Why this priority**: Only Preference is used by a real screen in this change. The other four are built now so that later moves don't each need to change the shared foundation.

**Independent Test**: Unit tests for each kind: Preference survives a full storage; History keeps only the newest items up to its maximum; Cache is removed before anything else when storage is full; Handoff returns its value once and then nothing; Contract is stored under its exact fixed name in the plain form the older code reads.

**Acceptance Scenarios**:

1. **Given** a History entry with a maximum of 20, **When** a 21st item is added, **Then** only the newest 20 are kept.
2. **Given** storage is full, **When** a value is written, **Then** Cache entries are removed first, then the oldest History entries, the write is retried, and Preference and Contract entries are never removed. If there is still no room, the write is skipped without an error.
3. **Given** a Handoff value was set, **When** the next screen reads it, **Then** it gets the value, **And** a second read gets nothing.
4. **Given** a Contract entry, **When** it is written, **Then** it is stored under its declared name, without the shared name prefix or extra wrapping, so the older code that reads that name keeps working.

---

### User Story 6 - Stored values stay tidy and new direct storage access is flagged (Priority: P3)

Values the product stores are easy to recognize, and values that are no longer declared are deleted. When a developer accesses browser storage directly outside the new storage, the linter flags it.

**Why this priority**: Without cleanup, renamed or removed entries pile up in users' browsers. Without the lint rule, the old habits come back.

**Independent Test**: Put a value with the product's storage prefix that isn't declared in the registry into storage, load the app, and confirm it's gone while declared entries and the old pre-change names are untouched. Run the linter on a file outside the new storage that accesses browser storage directly and confirm it reports a warning.

**Acceptance Scenarios**:

1. **Given** a stored value under the product's prefix that is not in the registry, **When** the app starts, **Then** it is deleted.
2. **Given** values stored under the old pre-change names (`dot-uve-palette-layout-mode`, `dot-uve-palette-sort-options`, `dot-favorite-content-types`), **When** the app starts, **Then** they are left untouched (not read, not migrated, not deleted).
3. **Given** a file outside the new storage, dotcms-js, the SDK libraries, specs and test setup, **When** it accesses `localStorage` or `sessionStorage` directly, **Then** the linter reports a warning, not an error.

### Edge Cases

- **Storage full when writing a Preference**: Cache and then History entries are removed to make room. If there is still no room, the write is skipped silently. The value on screen still updates for the session.
- **User not known yet**: per-user entries return the default and don't write. Once the user is known, they show that user's saved values.
- **User changes in the same page (sign out, sign in as someone else)**: per-user entries switch to the new user's values.
- **Login As starts or ends while the editor is open**: reads switch to the admin's own values, and per-user writes stop (or resume) accordingly.
- **Another tab writes a value**: the open screen updates to it. If that write is corrupt or fails its check, the screen shows the default.
- **A content type in favorites is later deleted or renamed**: the stored favorite stays until the user removes it, as it does today.
- **Content Drive "New" dialog**: it reuses the palette in selection mode, which always shows grid view, hides the grid/list switch and doesn't show favorites. The only saved choice it can change is the sort, and it uses the same saved sort as the UVE palette. This replaces the opt-out added in #36079 on purpose. Before this change the palette saved to browser-wide keys shared by everyone on that browser, so turning saving off kept the dialog from changing them. Now the values are saved per user, and in this dialog only the sort can change. So the opt-out no longer protects anything, and the same list of content types keeps the same order for that user in both places. Separate entries for the dialog would bring back a split this work removes, for a single control.
- **Two developers declare the same path**: the registry is one tree, so a duplicate path fails at build time.

## Requirements *(mandatory)*

### Functional Requirements

**Foundation**

- **FR-001**: The system MUST provide a single registry that declares every value core-web keeps in browser storage. Each entry is identified by its path in the registry (for example `uve.palette.layout`).
- **FR-002**: The system MUST provide the five entry kinds described in User Story 5 (Preference, History, Cache, Handoff, Contract), with the locations, sharing and full-storage behavior given there. Location, sharing and version MUST be overridable per entry.
- **FR-003**: The type of each entry's value MUST come from its default. An entry whose value is not a plain true/false, number or text MUST declare a check. Reusable checks MUST cover true/false, number, text, "one of these values", "list of X" and "map of text to X".
- **FR-004**: Reading an entry MUST NEVER throw. A missing, unreadable, wrong-shaped, older-version or blocked value MUST return the entry's default. Writing MUST NEVER throw.
- **FR-005**: Values (except Contract entries) MUST be stored under names of the form `dotcms:<scope>:<path>`, with a lowercase prefix. The scope is `u=<userId>` for per-user entries and `app` for shared ones, for example `dotcms:u=dotcms.org.1:uve.palette.layout`.
- **FR-006**: Values (except Contract entries) MUST be stored together with the entry's version and the time they were last written. Increasing an entry's version MUST make previously saved values read as the default.
- **FR-007**: Per-user entries MUST use the ID of the person actually signed in, never the user being impersonated through Login As. Until that ID is known, per-user entries MUST return their defaults and MUST NOT write.
- **FR-008**: While Login As is active, per-user entries (Preference and History by default) MUST read the signed-in admin's own saved values. Changes MUST update the in-memory value only and MUST NOT be written to storage. Shared entries (Cache, Handoff, Contract) MUST keep writing normally.
- **FR-009**: When storage is full, a write MUST free space in this order: Cache entries first, then the oldest History entries, then retry. Preference and Contract entries MUST never be removed to make room.
- **FR-010**: A History entry with a maximum MUST keep only the newest items up to that maximum.
- **FR-011**: A Handoff entry MUST be readable once. Reading it returns the value and deletes it.
- **FR-012**: A Contract entry MUST be stored under its declared name, in the plain form that the existing JSP and dotcms-js code reads.
- **FR-013**: The system MUST offer three ways to use an entry, all reading and writing the same stored value:
  - a plain one that needs no Angular (get, set, remove, read-once), for code outside Angular such as the block editors;
  - a reactive value for Angular components and services, which updates when another tab changes the value or when the signed-in user changes;
  - a way for a SignalStore to keep some of its top-level state fields in storage.
- **FR-014**: When the app starts, it MUST delete every stored value whose name starts with `dotcms:` but which is not declared in the registry. It MUST NOT touch values with other names.
- **FR-015**: A lint rule MUST warn (not error) on direct `localStorage` or `sessionStorage` access in core-web, except in the new storage itself, dotcms-js, the SDK libraries, spec files and test setup files.

**UVE palette**

- **FR-016**: The registry MUST declare three UVE palette entries, all of the Preference kind:
  - view: grid or list, default grid;
  - sort: the palette's sort option, default the palette's current default sort;
  - favorites: favorite content types, default none.
- **FR-017**: The UVE palette MUST read and save its view, sort and favorites only through those entries. Its store MAY be restructured to do this, including lifting the sort out of the search parameters into its own field.
- **FR-018**: Favorite content types MUST keep the current behavior for their callers (add, remove, replace all, get all, prevent duplicates). Only where they are stored changes.
- **FR-019**: The palette's types for view mode and sort option MUST move to the shared models library, so the registry can reference them without depending on the editor.
- **FR-020**: The palette's old storage name constants and the switch that let a screen turn palette saving off MUST be removed, including where Content Drive's "New" dialog used it.
- **FR-021**: Values saved under the old pre-change names MUST NOT be read, migrated or deleted. Users start fresh with the defaults.

### Key Entities

- **Registry**: the one tree of every declared stored value; the source of truth for the startup cleanup.
- **Entry**: one declared value. It has a path, a kind, a default, an optional check, a version, a location (long-lived or tab-only), and a sharing setting (per user or shared). Contract entries also have a fixed raw name.
- **Stored value**: what lands in browser storage: the entry's version, when it was last written, and the data. Contract entries store only the plain data.
- **Storage context**: the ID of the person actually signed in and whether Login As is active. It decides which per-user values are read and whether per-user writes happen.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In manual QA, the palette's view, sort and favorites survive a reload and a return visit 100% of the time, for each of at least two users on the same browser, with neither user seeing the other's choices.
- **SC-002**: After a full Login As session that changes the view, sort and favorites, the admin's and the impersonated user's saved palette values are byte-for-byte what they were before the session.
- **SC-003**: Unit tests cover all five entry kinds, and for each one, missing, corrupt, wrong-shape, older-version, blocked-storage and full-storage cases. No test sees an exception from a storage read or write.
- **SC-004**: After this change, the UVE palette code and the favorites service contain zero direct browser storage accesses. The lint warning count for core-web goes down by the files moved and up by none.
- **SC-005**: A developer can move one more saved value onto the storage by adding one registry entry and changing only the code that uses it, with no change to the storage foundation itself.
- **SC-006**: After an entry is renamed or removed from the registry, its old stored value is gone from the browser after the next app load.

## Legacy Considerations *(dotCMS-specific — mandatory)*

- **Existing behavior touched**: The UVE palette (view mode, sort, favorites) and Content Drive's "New" dialog, which reuses the palette. Other places that use browser storage directly (about 37 files across core-web, including the legacy-era `DotLocalstorageService`, the persisted-query helpers and `DotSessionStorageService`) are not changed in this work. They only start getting lint warnings.
- **Backward-compatibility expectations**:
  - Users lose their saved palette view, sort and favorites once, because old values aren't migrated. That was decided.
  - No REST, GraphQL, database or index contract changes, so rollback is safe. Rolling back brings back the old names, which are still in the browser untouched.
  - The existing storage services keep working until a later step deletes them.
- **Known related decisions**:
  - Source proposal "Proposal: typed browser storage for core-web" (2026-10-23).
  - Decisions in this spec's Assumptions change that proposal: Login As doesn't save per-user values, old keys are neither migrated nor deleted, all five kinds ship now, and Content Drive's opt-out is removed.
  - The plan phase will check `dotCMS/platform-adrs`.

## Assumptions

- **Decisions from the proposal discussion (2026-12-04)**:
  - Only UVE moves in this change.
  - All five kinds ship now.
  - Login As reads the admin's own values and never writes per-user ones.
  - Old keys are neither migrated nor deleted. Everything starts fresh under the `dotcms:` prefix.
  - Palette types move to the shared models library.
  - The UVE store may be restructured as needed.
  - Content Drive's palette opt-out is removed, and Content Drive shares the palette's saved sort and favorites.
  - Delivery is one implementation PR.
- **Where the user ID comes from**: the person actually signed in is the real user held by the login service (dotcms-js). The current-user endpoint and the global store's logged-in user report the impersonated user during Login As, so they are not used for the ID.
- **Out of scope**:
  - dotcms-js and the SDK libraries;
  - server-side storage of preferences;
  - moving any feature other than UVE;
  - making the lint rule an error;
  - deleting `DotLocalstorageService`, the persisted-query helpers and `DotSessionStorageService`. These are later rollout steps.
- **Startup cleanup**: it runs in the main admin app (`dotcms-ui`). Other entry points that don't load that app (for example, standalone block editors) don't run it. They still read and write through the plain API.
- **Favorites**: they keep storing the content type details they store today, so the palette can show favorites without another request.
- **Tests**: no backend, Postman or integration tests apply, because there is no server change. Coverage is unit tests (Vitest) for the storage foundation, the palette store and the favorites service, plus a manual QA pass for the stories above. An end-to-end test is not planned; the plan phase decides whether one is worth adding.
