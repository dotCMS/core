# Feature Specification: Edit the Page Layout While Editing the Page

**Feature Branch**: `claude/project-thread-6lsgbe`

**Created**: 2026-12-26

**Status**: Draft

**Type**: New Feature

**Input**: User description: "Delete the layout editor from UVE and allow the user to edit the layout of the page in the context of the page editing. Give the user the choice to edit the layout for every page (the template) or just for this page. It must work for headless pages from day one. Remove the layout editor button and code from the visual editor screen."

## Summary

Today the Universal Visual Editor (UVE) has a separate **Layout** screen: an abstract grid of boxes, away from the page. This feature removes that screen. Rows, columns and containers are edited on the page itself and in the existing **Layers** tab of the left palette, on traditional and headless pages alike.

The first time an editor changes the layout of a page that uses a shared template, they choose: **just this page**, or **every page that uses this template**.

Three things were added after editors tried the first version (2026-12-26): the page lies on a canvas that can be zoomed out to see it whole, the edit panel shows the properties of whatever is selected, and the content tools are redesigned so content, rows and columns follow the same rules.

### What exists today

| Capability | Layout screen | Layers tab | After this feature |
|---|---|---|---|
| Move a row, move a column inside its row | Yes | Yes | Canvas and Layers |
| Name a row or column | No | Yes | Edit panel and Layers |
| Add a row or column | Yes | No | Canvas and Layers |
| Delete a row | Yes | No | Canvas, edit panel and Layers |
| Delete a column | Yes | No | Edit panel and Layers |
| Resize a column, leave empty space beside it | Yes | No | Canvas and Layers |
| Move a column to another row | Yes | No | Canvas and Layers |
| Add or remove a container in a column | Yes | No | Canvas, edit panel and Layers |
| Reorder the containers in a column | No | No | Edit panel |
| Style classes on a row or column | Yes | No | Edit panel |
| Theme, header, footer, sidebar and its containers | Yes | No | Layers |
| Choose between this page and every page | No | No | Yes |

Both places already save to **this page only, without saying so**: the first layout change on a page with a shared template gives the page its own copy of the layout, and the page stops following the template. Dragging a row in the Layers tab does this too.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Change the layout on the page, for this page (Priority: P1)

An editor working on a page adds a row, drops a container in it, and makes a column wider, without leaving the page. They see the real page change, not a grid of boxes.

**Why this priority**: It is the core of the feature, and it matches how layout changes are saved today.

**Independent Test**: On a page with a shared template, perform every operation in the table above, choosing "Just this page". Confirm the page changes and another page on the same template does not.

**Acceptance Scenarios**:

1. **Given** a page in edit mode, **When** the editor hovers the boundary between two rows and adds a row, **Then** an empty row with one column appears there and can receive a container.
2. **Given** a row with two columns, **When** the editor drags the edge between them, **Then** a guide line follows the 12-column grid, and the result is saved when they release. A traditional page shows the new widths after the save. A headless page can show them during the drag.
3. **Given** a column holding content, **When** the editor moves it to another row with enough room, **Then** its containers and their content move with it.
3a. **Given** a selected row or column, **When** the editor uses its arrow buttons on the page, **Then** it moves one place, stays selected, and the arrows stay in place to be used again. Rows and columns are dragged only in Layers.
4. **Given** a column holding content, **When** the editor deletes it, **Then** a confirmation says how many content items will leave the page, and nothing changes if they cancel.
5. **Given** "Just this page" was chosen, **When** the change is saved, **Then** no other page changes, and the editor shows that this page now has its own layout.

---

### User Story 2 - The same on a headless page (Priority: P1)

An editor does all of User Story 1 on a page rendered by a separate front-end application through the dotCMS SDKs.

**Why this priority**: Headless support is required from day one.

**Independent Test**: Repeat User Story 1 on the React, Angular and Vue example sites, and on a site running the SDK version published before this feature.

**Acceptance Scenarios**:

1. **Given** a headless page rendered with the SDK's layout component, **When** the editor changes the layout, **Then** every body operation in User Story 1 works on the canvas.
2. **Given** a site on an SDK published before this feature, **When** the editor works on rows and columns that hold containers, **Then** the canvas controls work there without the site upgrading its SDK.
3. **Given** the same site, **When** a column has no container, **Then** no canvas controls are shown for that column, and it can be edited in Layers. Hover controls appear over content, not over empty space.
4. **Given** a site that renders its layout with its own code, **When** the page does not report enough to place controls, **Then** every operation is still available in Layers, and no misplaced control is shown.

---

### User Story 3 - Change the layout for every page (Priority: P2)

An editor changes a layout shared by many pages, knowing how many pages that affects.

**Why this priority**: It is new to UVE and carries the most risk, since one action can remove content from many pages. It builds on User Story 1.

**Independent Test**: With three pages on one template, change the layout from one of them choosing "Every page". Confirm all three show the new layout with each content item still in its own container.

**Acceptance Scenarios**:

1. **Given** a page on a shared template, **When** the editor makes the first layout change since opening it, **Then** they are asked to choose "Just this page" or "Every page using *template name* (*N* pages)" before anything is saved, and told that "Every page" goes live on save. The question opens in a dialog and looks like the one asked for content shared by several pages. One click answers it.
2. **Given** "Every page" was chosen, **When** the change is saved, **Then** the template changes, this page keeps following it, and live pages show layout and content that match.
3. **Given** "Every page" is active, **When** the editor deletes a column whose container holds content on any affected page, **Then** the confirmation gives the number of pages and content items affected.
4. **Given** the editor may edit the page but not edit and publish the template, **When** they are asked to choose, **Then** "Every page" is disabled with the reason.
5. **Given** a choice was made, **When** the editor makes more layout changes on that page, **Then** they are not asked again and the active choice stays visible. They can switch from "Every page" to "Just this page".

---

### User Story 4 - The Layout screen is gone (Priority: P1, released last)

The Layout button no longer appears in the visual editor, and its code is removed.

**Why this priority**: It is an explicit goal. It ships in the same release, after the other stories, so no operation is missing at any point.

**Independent Test**: Confirm the button is absent, an old bookmark still lands on the page, and the Templates screen is unchanged.

**Acceptance Scenarios**:

1. **Given** any page in the visual editor, **When** the navigation is shown, **Then** it has no Layout entry.
2. **Given** a bookmark to the old Layout screen, **When** it is opened, **Then** the same page opens for editing, with its language, site and variant preserved.
3. **Given** the Templates screen, **When** a template is edited there, **Then** it works as before. Its grid builder is a separate use of the same component and is kept.

---

### User Story 5 - See the whole page while editing it (Priority: P2)

An editor zooms out to see the full page, as in a design tool, and the row and column controls stay attached to it.

**Independent Test**: On a page taller and wider than the window, use "Fit page", then zoom in on one row and edit it.

**Acceptance Scenarios**:

1. **Given** a page in edit mode, **When** the editor zooms out, **Then** the page keeps its own width and is scaled as a whole, instead of reflowing or leaving empty space.
2. **Given** any zoom, **When** a row is selected, **Then** its cell in the bar beside the page and its column headers stay aligned with it. The bar is separate from the page and the headers reach both edges of it.
3. **Given** a row or column is selected, **When** the edit panel is open, **Then** it shows that row's or column's properties, and changes there save as they are made.
4. **Given** preview, a device size or a social preview, **When** it is opened, **Then** it looks as it did before this feature.

---

### User Story 6 - Work on content with one set of tools (Priority: P2)

An editor points at content, clicks it and finds its actions there, as in other visual editors.

**Independent Test**: On a traditional page with content built from several code files, do every action below. Repeat with the bar only on a site using an SDK published before this feature.

**Acceptance Scenarios**:

1. **Given** nothing is selected, **When** the editor points at content, **Then** it shows its outline, its name, and a "+" on its top and bottom edges to add content there.
2. **Given** content, **When** the editor clicks it, **Then** it is selected and a small bar offers drag, Edit, its code files if it has any, and a menu with every other action. A click never starts text editing.
3. **Given** content on a page whose SDK reports it, **When** the editor right-clicks it, **Then** the same menu opens at the pointer.
4. **Given** the same page, **When** the editor double-clicks content, **Then** its text is edited in place where that is possible, and otherwise its fields open in the edit panel.
5. **Given** selected content, **When** the editor presses Delete, **Then** they are asked to confirm removing it. While text is being typed the key only deletes text.
6. **Given** content built from parsed files, **When** its code button is used, **Then** one file opens directly and several are listed once each, with their folder when names repeat. A file the editor may not change is marked "View only" and opens read-only.
7. **Given** a row or column is selected, **When** the editor points at content, **Then** it looks the same as with nothing selected: a thin outline, its name inside it and the "+" buttons, which stay clear of the column headers and the outline of the selected row.
8. **Given** an action the editor cannot use, **When** the menu is open, **Then** the action is disabled and says why.

### Edge Cases

- **The page already has its own layout**: there is no choice to offer. The editor sees that the page has its own layout, and changes apply to this page. To follow a shared template again they pick one in page properties, as today.
- **Hand-coded (advanced) template**: there are no rows or columns to edit. No layout controls appear, and Layers keeps its current explanation.
- **System template**: it cannot be changed, so only "Just this page" is offered.
- **No enterprise license**: the server sends the editor no layout, as today, so no layout controls appear.
- **Page locked by someone else, or preview or live mode**: no layout controls appear.
- **Editing an experiment variant**: only "Just this page" is offered, and it applies to that variant alone.
- **A save fails**: the canvas returns to the last saved layout and the editor sees a persistent error with a retry.
- **Someone else saved the template meanwhile**: an "Every page" save is refused with an explanation, instead of overwriting their work.
- **A column with no container**: editable on the canvas on traditional pages and on sites with an updated SDK. On an earlier SDK it is editable in Layers only.
- **A column too narrow to hold controls**: still selectable in Layers.
- **The last row, or the last column in a row**: the last row cannot be deleted. Deleting the last column deletes its row.
- **A page with a section as tall as the screen (100vh)**: the section grows with the frame, so the page has no full height. It keeps a frame of one screen and scrolls inside it.
- **Content too low to hold its controls**, such as a divider: the editor gives it a larger place to point at and click.
- **A link or button inside content**: the first click selects the content, a second click follows the link, and a double-click does not.
- **Sidebar on a headless page**: the SDKs do not render sidebars yet (#33228). It can be configured in Layers, with a note that the site decides whether to display it.

## Requirements *(mandatory)*

### Functional Requirements

**Editing in context**

- **FR-001**: Editors MUST be able to perform every operation in the "What exists today" table without leaving the page being edited.
- **FR-002**: Row, column and container operations MUST be available where the table says. Theme, header, footer and sidebar MUST be available in Layers.
- **FR-003**: Every operation MUST be possible in Layers or the edit panel with the keyboard alone.
- **FR-004**: Layout controls MUST be distinguishable from content controls, and MUST NOT get in the way of selecting, dragging or editing content.
- **FR-005**: Controls MUST be drawn by the editor over the page. They MUST NOT change the page's own markup or styles, and MUST NOT add any script to the customer's page beyond what it loads for editing today. The marker that edit mode already writes for each parsed file MAY also carry the file's path.
- **FR-006**: Content MUST stay in its container through every move, resize and rename.
- **FR-006a**: The interface MUST be built with PrimeNG components used through their own APIs and the existing theme: buttons, dialogs, menus, form fields, messages and notifications. No custom version of something PrimeNG provides, and no style overrides of its components. PrimeNG has no component for outlines, guide lines and drag handles placed over the page; those MAY be custom, and are limited to position and drawing.

**Canvas and edit panel**

- **FR-026**: While a page is edited it MUST keep its own width and be scaled as a whole, with commands to fit the whole page and to fit its width. Row and column controls MUST stay attached to it at every zoom.
- **FR-027**: The edit panel MUST show the properties of the selected element: content, row or column. Actions on it MUST stay beside it on the canvas, except deleting a column, which is only in the edit panel and Layers.
- **FR-028**: Containers in a column MUST be reorderable with buttons that also work from the keyboard, and keep their content.
- **FR-028a**: On the canvas, rows and columns MUST move with arrow buttons and not by dragging. A control MUST NOT show a drag cursor where nothing can be dragged.
- **FR-029**: Color MUST have one meaning: thin gray separates, the primary color marks what is selected or can be added.

**Content tools**

- **FR-030**: The tools MUST appear in steps: outline, name and "+" when pointing, a small bar when selected, everything else in one menu. The menu MUST be the same from the bar and from a right-click.
- **FR-031**: Only one set of controls, for content or for rows and columns, MUST be active at a time.
- **FR-032**: Content MUST be movable up and down with the keyboard, and its column and row selectable from its menu.
- **FR-033**: Code files MUST be listed once each, and the permission shown MUST be the file's own. The server keeps enforcing it on save.

**Headless**

- **FR-007**: FR-001 to FR-006 MUST hold for traditional pages and for pages rendered by the React, Angular and Vue SDKs. On an SDK published before this feature, the canvas part of FR-002 is limited as described in FR-008.
- **FR-008**: On an SDK published before this feature, canvas controls MUST work for rows and columns that hold containers, using the container positions the SDK already reports. Where a page does not report enough to place a control accurately, the editor MUST omit that control and keep Layers fully functional.
- **FR-008a**: Right-click, double-click and the Delete key inside a page need a message from its SDK. On a site whose SDK does not send it, the same actions MUST be available on the bar and its menu; Edit opens the content's fields, where its text can be changed.
- **FR-009**: A newer editor MUST work with an already published SDK, and a newer SDK with an older editor.

**Choosing the scope**

- **FR-010**: Before the first layout change on a page with a shared template is saved, the editor MUST ask whether it applies to this page or to every page using the template. Cancelling MUST save nothing. The question MUST be a dialog that reuses the choice shown for shared content, and MUST appear at the first change, not when a row or column is selected. This covers changes made in Layers, which today detach the page silently.
- **FR-011**: The choice MUST show the template name and the number of pages using it, counting pages the user cannot see.
- **FR-012**: The choice MUST last until the editor leaves the page and stay visible. It MUST NOT carry over to another page. An editor MUST be able to switch from "Every page" to "Just this page". Once a "Just this page" change is saved the page no longer follows the template, so the reverse switch is not offered.
- **FR-013**: "Every page" MUST require permission to edit and to publish the template, enforced by the server and not only by the interface.
- **FR-014**: "Just this page" MUST keep today's permission rule: edit permission on the page.
- **FR-015**: An option that is unavailable MUST be shown disabled with its reason.

**Saving**

- **FR-016**: Each completed operation MUST be saved without a separate save step. No further layout change may start until it finishes.
- **FR-017**: An "Every page" save MUST make the template change live in the same step, so live pages never show the old layout with content placed for the new one. *(Decision D1.)*
- **FR-018**: An "Every page" save MUST keep content in its container on all affected pages, in every language, persona and experiment variant, including pages the user cannot see.
- **FR-019**: A layout change made in an experiment variant MUST NOT alter the original page or other variants.
- **FR-020**: Deleting anything that holds content MUST ask for confirmation, stating how much content is affected and, for "Every page", on how many pages.
- **FR-021**: The editor MUST show whether the layout is saving, saved or failed, and offer a retry after a failure.
- **FR-022**: An "Every page" save MUST be refused if the template changed since the page was loaded.

**Removal**

- **FR-023**: The Layout entry, its screen, and code used only by them MUST be removed from the visual editor.
- **FR-024**: Links to the old screen MUST open the same page for editing, with its parameters preserved.
- **FR-025**: The Templates screen and its grid builder MUST keep working unchanged.

### Key Entities

- **Template**: a layout and theme shared by any number of pages. It has a draft and a live version.
- **Page-specific layout**: a layout belonging to one page. Once a page has one, it no longer follows a shared template.
- **Layout**: ordered rows; each row has columns with a width and position on a 12-column grid; each column has containers. Also header, footer and an optional sidebar.
- **Content placement**: which content sits in which container of a page. It is separate from the layout, and has no draft and live versions.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: All operations offered by the removed screen can be completed in the page editor on a traditional page and on React, Angular and Vue pages.
- **SC-002**: Adding a row with a container and placing content in it takes no screen change. Today it takes two.
- **SC-003**: In a test with 50 pages on one template, an "Every page" move, add or resize leaves every content item in its original container on all 50, including variants and pages the user cannot see.
- **SC-004**: No layout change to a page with a shared template is saved before the editor has chosen its scope.
- **SC-005**: At no point after an "Every page" save does a live page show content in a container it was not placed in.
- **SC-006**: The visual editor contains no route, button or component of the old Layout screen, and the Templates screen's existing tests pass without changes.
- **SC-007**: On a site using an SDK published before this feature, every action in the content menu works, and every text can be edited through its fields.

## Legacy Considerations *(dotCMS-specific — mandatory)*

- **Existing behavior touched**: the visual editor, its SDK messages, the saving of page layouts and templates, and the placement of content in containers. The last two are long-standing legacy areas shared with the Templates screen, push publishing and experiments.
- **Current behavior that "Every page" would expose.** Found by reading the code, not yet reproduced; planning starts by confirming each with a test:
  - *Content placement has no draft.* When a container is moved or removed, content placement changes at once for the live page too, while the live layout stays as it was until it is published (`MultiTreeAPIImpl.updateMultiTrees`). On a shared template this reaches every page.
  - *Removed containers lose their content placement immediately* by default (`DELETE_ORPHANED_CONTENTS_FROM_CONTAINER`).
  - *Publishing one page also publishes its template* (`HTMLPageHook`). An unpublished shared layout goes live for all pages when any one of them is published.
  - *Only the current variant is updated* when a template changes, and *pages the user cannot read are skipped* (`TemplateAPIImpl.updateMultiTrees`, `HTMLPageAssetAPIImpl.findPagesByTemplate`). FR-018 closes both.
  - *A variant of a page with its own layout appears to share that layout with the original* (`PageResourceHelper.checkoutTemplate`). FR-019 closes this.
- **Backward-compatibility expectations**: existing pages, templates and API calls keep working. "Just this page" saves as it does today. No deprecations besides the Layout screen.
- **Known related decisions**:
  - A page with a running experiment can still have its layout edited (#37308).
  - The editor locks the canvas during a layout save to prevent content loss (#36197). FR-016 keeps this.
  - Open issues written for the Layout screen need revisiting: a save-state indicator (#37523, covered by FR-021), an optional manual save (#36165, not covered), themes from other sites missing in the selector (#32945) and changing the template from the Layout screen (#34280).

## Feasibility checks

Run on 2026-12-26 against dotCMS 26.12.23-01 in Docker, in the real visual editor, and a small Next.js app using the published `@dotcms/react` 26.12.23-1. No script was added to the page and the SDK was not changed.

| Check | Result |
|---|---|
| Traditional page, system theme, 4 rows | Every column in multi-column rows was located exactly, including one with no container. The single-column row was located by a wrapper around it, up to 41 px wider on each side |
| Traditional page, custom theme with nested wrappers | Same result: exact in multi-column rows, the wrapper in the single-column row |
| Traditional page, custom theme with extra elements between columns | Rows and columns **cannot** be located from the page structure. Container positions are still reported |
| Heavy traditional page, 29 rows and 207 containers | Locating everything took about 4 ms per frame while scrolling, 14 ms at worst. Most frames stayed at 60 per second; the slowest 5% took about 25 ms |
| Headless page, positions | 6 of 7 columns placed with no error. The seventh has no container and is not reported, as expected |
| Headless page, layout not yet saved | The page redrew with all its content in about 30 ms per step, and the saved layout did not change |

What this means for the design:

- When the page structure does not match the layout, a traditional page falls back to container positions, as headless pages do. A control is never placed from a guess.
- In a single-column row, the column outline follows the container, not the wrapper around it.

The same flow was later run on small Angular and Vue sites with their published SDKs, and worked on both.

**Not yet proven**

- Dragging on a heavy headless page.
- The canvas and the content tools on Angular and Vue sites. They were tried on a traditional page and on Next.js.
- Sites that render layouts with their own code: whether any canvas controls can work, or only Layers.

If one of these fails, FR-008 applies: the control is omitted and Layers covers the operation.

## Decision

**D1 - An "Every page" change goes live on save** (decided 2026-12-26). Layout and content placement change together on all live pages. It needs publish permission, and visitors see each step of a larger redesign.

Two alternatives were rejected:

- **A real draft, live on publish.** It first requires content placement to have a draft, and publishing a page to stop publishing its template: a larger server change touching how live pages are rendered.
- **The draft behavior as it is today.** Live pages could show content in the wrong container until someone publishes.

## Out of Scope

- Rendering sidebars in the SDKs (#33228).
- Editing hand-coded templates.
- Returning a page to its former template with one click, or saving a page's layout as a new shared template.
- Undoing layout changes.
- A manual-save mode for layout changes (#36165).
- Touch devices.

## Assumptions

- Neither option is preselected. The two have very different reach, so the editor has to pick one.
- "Remove the layout editor" means the Layout screen inside the visual editor. The Templates screen stays.
- "Headless from day one" covers the React, Angular and Vue SDKs. Sites that render layouts with their own code get Layers.
- What an SDK update adds is small: right-click, double-click and the Delete key inside the page, the position of columns with no container, exact row edges when a row has padding, and hover over empty space.
- The number of pages comes from the server and is recalculated when the choice is shown.
