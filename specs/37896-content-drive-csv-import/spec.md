# Feature Specification: Import content from a CSV in Content Drive

**Feature Branch**: `issue-37896-content-drive-csv-import`

**Created**: 2026-10-12

**Status**: Draft

**Type**: New Feature

**Input**: GitHub issue dotCMS/core#37896 (epic #37928), adjusted by the developer's description of
the flow and by the review of PR #37995. Content Drive has no way to import content from a CSV, so
users still go to the legacy Content Search import. This feature adds an "Import CSV" option to
Content Drive's Upload control. It opens a dialog with the same capabilities as Content Search's
import (content type, language, workflow action, key fields, CSV file, sample CSV download) and a
preview that shows what will be created or updated, where the rows will land, and every warning and
error, in Content Drive's own UI. The import then runs in the background: the Drive's status toast
shows it running and, when it ends, a summary of what was created, updated and failed. Design is not
available yet.

## Clarifications

### Session 2026-10-12

The developer's description of the flow differs from the issue in these places. The developer's
version is the one this spec follows:

- **Non-indexed fields** are not listed as key fields at all. The issue (and legacy) list them
  disabled.
- **The preview is shown with Content Drive's UI**, not as the plain text lists Content Search
  shows (summary, warnings, errors).
- **Failures are shown to the user with what went wrong**, and the user can fix the form or the
  file and try again.

Other decisions:

- **Content type selector**: the Drive's existing content type filter (base types plus the
  content types under each) is reused if it can be adapted to single selection. If that gets
  complicated, a plain single-select dropdown is used instead.
- Q: Can the user import when the preview has errors? → A: Yes, exactly as Content Search: rows
  with errors are skipped, after a warning and confirmation.
- Q: Which columns does the sample CSV have? → A: The same as legacy. The new endpoint returns the
  file Content Search produces for that content type. (Changed: there is no new endpoint. Main
  moved Content Search's download to `/api/v1/content/_import/_template`, and the Drive uses it;
  see FR-024.)
- **Workflow actions**: the existing endpoint Content Search's import already uses,
  `GET /api/v1/workflow/initialactions/contenttype/{id}`, is enough. It returns the actions the user
  may run on new content of that type. No new endpoint is created.

### Session 2026-10-12 (PR #37995 review)

- Q: Should the import be synchronous (the user waits in the dialog) or asynchronous? → A:
  **Asynchronous.** After the user confirms, the dialog closes and the import keeps running in the
  Drive's status toast, the one upload and folder copy already use. Like those, it is restored after
  a reload or after leaving the Drive and coming back.
- Q: Which site does the import use? → A: **The site the Drive is browsing, sent with the
  request.** The import endpoint currently takes it from the server session, which two browser tabs
  on different sites share. The endpoint gains an optional site parameter, and the Drive always
  sends it. Callers that don't send it keep today's behavior. (Narrowed during planning: see the
  next session.)
- **Drag-and-drop import stays out of scope**, as the issue states: its "Out of scope" section
  lists "Drag and drop import", and one of its acceptance criteria says dropping a `.csv` uploads it
  as a file with no import prompt. The reason given there still holds: each row lands where its CSV
  says, not in the folder the file was dropped on, which would be confusing.
- The preview summary shows **where the rows will land**: how many rows go to each site/folder.
  (Corrected during planning: see the next session.)
- **Language is prefilled with the language the user is working in** in the Drive, not the system
  default language.
- Warnings and errors in the preview are listed **in line-number order**, so a row's problems can be
  found by its line.
- The sample CSV endpoint is a **REST equivalent** of Content Search's sample download. Content
  Search keeps its own download unchanged. (Changed: both now use the same endpoint,
  `/api/v1/content/_import/_template`; see FR-024.)

### Session 2026-10-12 (PR #37995 review, second round)

- **No progress, no Cancel, no full result after the import.** The import's progress can't be
  tracked, so the status toast shows an indefinite loading state while it runs, as it does for
  upload and folder copy. Cancel is dropped; it needs a better design first. When the import ends,
  the toast shows only a summary (created, updated and failed counts), like upload and folder copy.
  The "View results" dialog with the full report, and the "Import more" action that lived in it,
  are dropped; a better way to show a full report after the import is left for later. Row-level
  detail is available in the preview.
- **Upload is always available**, whatever the user's permissions on the current folder, because
  the import is not tied to that folder. Its options depend on the folder: the asset and file
  upload options appear only when the user can upload into the current folder, and "Import CSV" is
  always there. In a folder that pins a default file type, Upload offers that type plus "Import
  CSV", instead of opening the file picker straight away.
- **Preview is never disabled.** Clicking it with something missing shows a clear message for each
  missing or invalid input.
- **The file picker only accepts `.csv` files**, so there's no error for other file types. (Changed
  in manual testing: a dropped file can be of any kind. See the 2026-11-30 session.)
- **The sample CSV reuses the existing behavior** as it is, so this spec doesn't restate its
  content. It only requires the link to be disabled until a content type is picked. (Changed in
  the UI review: see the 2026-10-14 session.)
- **Retrying means submitting again.** The import endpoint has no retry operation, and the import
  job is never retried by the server. A user retries by fixing the form or the file and previewing
  or importing again.

### Session 2026-10-13 (planning: corrections from the code)

Planning traced the import code and found that the spec described row placement wrongly. The
developer chose to keep the legacy behavior:

- **Rows are placed exactly as in Content Search today.** A row goes to the site/folder in its
  CSV's site/folder column. If the CSV has no such column, the row goes to the content type's
  default site/folder (often System Host), not to the root of any site. A row whose site/folder
  cell is empty is a row error. The earlier wording ("rows without one go to the site root")
  was wrong and is replaced throughout.
- **What the site parameter changes.** The server session's site is not used to place rows. It is
  used to resolve references inside the row, such as File and Image field values. The site sent by
  the Drive replaces the session's site for exactly that. This keeps two tabs on different sites
  from resolving each other's references, without changing where rows land.
- **Content type selector.** Adapting the Drive's content type filter to single selection proved
  too costly for a shared component, so the form uses a plain single-select dropdown, as the spec
  allowed. No existing API lists only the content types a user can write to, so the server gains a
  way to list them. (Changed in the UI review: see the next session.)

### Session 2026-10-14 (UI review)

- **Content type selector.** The form reuses the shared single-select content type selector the
  rest of the UI already uses, so it copes with any number of content types: it loads them page by
  page as the user scrolls and searches on the server. The list keeps the rule above (only the
  content types the user can write to, never Host, as Content Search), so the shared selector is
  fed by the server's list of those types, which gains paging and search. The list is no longer
  grouped by base type.
- **Language is labelled "Locale"** in the form. It is the same input and the same value.
- **The sample download appears once a content type is picked**, as a "Download CSV File" button,
  instead of a link that is disabled until then.
- **Warnings and errors are collapsible sections**, each opened and closed on its own, both open
  when the preview appears. A section with no entries is not shown, and with neither warnings nor
  errors there is no box at all. The preview scrolls as a whole, with a single scrollbar, however
  many messages there are. (Changed in manual testing: an Info section joins them, and all start
  closed. See the 2026-11-30 session.)

### Session 2026-10-15 (convergence)

- **A row whose folder doesn't exist is a row error.** The spec said such rows land at the site root
  with no error. A preview against a running instance showed the importer, unchanged from Content
  Search, reports them as errors ("The provided inode/path does not exist or is not associated with
  a valid Site or Folder."). The edge case now says so, and fixing those rows is no longer listed as
  out of scope, since there is nothing to fix.

### Session 2026-11-30 (manual testing)

Testing the dialog against a running instance led to these changes. The code follows them, and the
items below are updated to match:

- **Key fields are labelled "Match existing content by".** The hint says what matching does: rows
  that match update that content, the rest are created as new. Unique fields are listed first with
  a "Unique" badge, since matching by one of them finds at most one item. Nothing is picked by
  default; the placeholder says that every row is then created as new. It stays a multiselect, as in
  Content Search.
- **Multilingual makes "Match existing content by" required.** The note explains the
  `languageCode` and `countryCode` columns and why a field to match by is needed, and the field is
  marked required while Multilingual is picked.
- **The placement notice moves from the form to the preview.** The form no longer explains where
  rows land. The preview's list of destinations shows it for the actual file, and says when no row
  goes to the folder being viewed.
- **The preview has Errors, Warnings and Info sections, in that order, all closed at first,** so a
  long first section can't hide the others. Info holds the importer's informational notes, without
  the statistics lines the summary already shows.
- **Import is blocked when no row would be created or updated.** With at least one valid row it is
  allowed, errors or not, as before. The "rows will be skipped" wording and the "Import Valid Rows"
  label follow the failed-row count.
- **Workflow actions without a save step are left out.** They can't create content, so every row
  would fail. Content Search lists them; this is the one place the Drive offers less.
- **A file that isn't a CSV is refused with a message.** The picker only browses `.csv` files, but a
  file dropped onto it can be anything. The dialog says the file isn't a CSV and keeps the CSV
  already chosen.
- **The preview's messages are readable and not repeated.** Errors with a known code are told in
  plain words with the field's name ("URL Title must be unique, and "post-1" is already used.")
  instead of the importer's text, which reads like a stack trace. They are built from the
  message's code, field and value, never by parsing the text; other codes, and every warning,
  keep the importer's text. The same problem (same code, field and value) on several lines is
  listed once, naming all its lines with consecutive ones as ranges ("Lines 2–4, 6"); a different
  value is its own entry, so every value can be seen. The field and value under a message show
  only when the message doesn't already give them. Two warnings are left out: that no field was
  picked to match by, which the form already says, and that not all fields match the headers,
  which names nothing to fix. Info lists only the importer's coded notes, not its tallies. The
  counts in each section's header count these entries.
- **Importer fixes shared with Content Search.** Testing found messages at the wrong level and cases
  the preview reported differently from the import. These are fixed in the importer both screens
  use, so Content Search gets them too:
  - An unknown key field and a duplicated column header are warnings (the import goes on), not
    errors.
  - A row repeating a unique value already used earlier in the file is an error, and counted as
    failed, not as imported.
  - A row whose language doesn't exist is an error, instead of failing with no message.
  - A workflow action that doesn't exist is reported as such.
  - A row whose key fields match more than one item and that sets a unique field is an error, unless
    the field is unique per site and the items are on different sites.
  - The note on unique fields is informational, not a warning.

### Session 2026-11-30 (PR #38054 review)

The spec review of the implementation found decisions the spec didn't record, two gaps in the
code, and one limitation. They are recorded here and in the items they change:

- **The summary gives one "Will import" count**: the items that will be created plus those that
  will be updated, with the split shown on hover. It replaces two separate counts.
- **Content Type is prefilled** from the Drive's content type filter when that filter holds
  exactly one type and the user can write to it.
- **The writable content types endpoint leaves out the types the caller names** (`exclude`); it
  doesn't leave out Host by itself, since other callers may need it. The Drive always names Host.
- **A failed import still reports its counts.** The toast gives the server's message and the
  created, updated and failed counts, since rows may have been saved before it stopped (FR-020;
  the code didn't do this).
- **Known limitation: an import whose end the Drive doesn't see is not reported.** The status ends
  when the import's completion event arrives. If that event is missed (the events socket was
  reconnecting), the status keeps spinning; if the import finishes while the page reloads, the
  Drive restores only imports still running, so it shows no summary. Uploads, folder copies and
  folder deletes have the same two gaps. They are to be fixed for every kind of background run at
  once, with one list of the user's running and recently finished runs read on load and when the
  socket reconnects, rather than a fallback for imports alone (dotCMS/core#38378).
- **Every job queue starts jobs sooner.** The job queue now wakes an idle worker as soon as a job
  is created, instead of waiting for its next poll (up to 30 seconds after a quiet period). It
  applies to every queue, not only imports. A job can now finish before the response that created
  it returns; the Drive keeps such a completion until it tracks the job.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Import a CSV from Content Drive (Priority: P1)

An editor has a spreadsheet of items for one content type. In Content Drive they open Upload,
choose "Import CSV", pick the content type, a language and a workflow action, choose key fields,
attach the CSV, preview it, and confirm the import. The dialog closes and they keep working while
the status toast shows the import running. When it ends, the toast reports how many items were
created, updated and failed, and the Drive listing shows the new content.

**Why this priority**: This is the feature. It removes the last reason to go back to Content Search
for bulk loading.

**Independent Test**: In Content Drive, import a valid CSV with two new rows for any content type.
The dialog closes, the status toast shows the import running and then two created, and the listing
shows both items.

**Acceptance Scenarios**:

1. **Given** any folder in the Drive, **When** the user opens Upload, **Then** "Import CSV" is
   offered, whatever the user's permissions on that folder.
2. **Given** the user can't upload into the current folder, **When** they open Upload, **Then** the
   asset and file upload options are not offered, and "Import CSV" is.
3. **Given** a folder that pins a default file type, **When** the user opens Upload, **Then** it
   offers that file type and "Import CSV", instead of opening the file picker straight away.
4. **Given** the user chose "Import CSV", **When** the dialog opens, **Then** it shows Content Type,
   Language, Workflow Action, "Match existing content by" (the key fields), a CSV file picker and, once a content type is picked, a
   button to download a sample CSV.
5. **Given** a complete form and a preview, **When** the user confirms the import and the import
   starts, **Then** the dialog closes and the status toast shows the import running with an
   indefinite loading state.
6. **Given** an import is running, **When** the user reloads the page, or leaves the Drive and comes
   back, **Then** the status toast is shown again with the same import, as it is for upload and
   folder copy.
7. **Given** the import ended, **When** the user looks at the status toast, **Then** it shows a
   summary with the created, updated and failed counts.
8. **Given** the import ended while the user is in the Drive, **When** the toast reports it,
   **Then** the Drive listing refreshes and shows any new content in the current folder.
9. **Given** the user drops a `.csv` file onto the Drive, **When** the drop completes, **Then** it
   is uploaded as a file exactly as today, with no import.

---

### User Story 2 - The form only offers valid choices (Priority: P1)

The form only lists what the user can actually import with: content types they can write to, the
workflow actions they may run on new content of that type, and the fields that can serve as keys.

**Why this priority**: An option that can never work leads to a failed import after the user has
already uploaded a file. Legacy filters these lists, and the Drive must not offer more.

**Independent Test**: As a limited user, open the dialog: only content types they can write appear.
Pick one: only its permitted workflow actions and its indexed, importable fields appear.

**Acceptance Scenarios**:

1. **Given** the dialog is open, **When** the user opens Content Type, **Then** it lists only the
   content types they have write permission on, never Host, and lets them pick exactly one. It
   loads them page by page and searches them on the server, so it works with any number of
   content types.
2. **Given** a content type is picked, **When** the user opens Workflow Action, **Then** it lists
   only the actions Content Search's import offers for that type and user, except those without a
   save step, labelled with the action and its workflow scheme.
3. **Given** a content type is picked, **When** the user looks at Key Fields, **Then** only that
   type's indexed fields are listed; non-indexed fields, relationship fields, file and image fields,
   and layout fields are not shown. Unique fields come first, marked "Unique", and none is picked by
   default.
4. **Given** the user changes the content type, **When** the form updates, **Then** the workflow
   action and key fields are reset to match the new type.
5. **Given** the dialog opens, **When** the user looks at Language, **Then** it is prefilled with the
   language the user is working in in the Drive, and its list offers every language plus a
   "Multilingual file" option.
6. **Given** the user picks "Multilingual file", **When** the form updates, **Then** it explains
   that each row needs `languageCode` and `countryCode` columns and why a field to match by is
   needed, and "Match existing content by" is marked required.
7. **Given** a required input (content type, language, workflow action, file) is missing, or
   Multilingual is picked without a key field, **When** the user clicks Preview, **Then** no preview
   starts and the form shows a clear message on each input that needs attention.
8. **Given** the user opens the file picker, **When** they browse for a file, **Then** only `.csv`
   files can be chosen.
9. **Given** a CSV is chosen, **When** the user drops a file that isn't a CSV onto the picker,
   **Then** the dialog says the file isn't a CSV, and the CSV already chosen stays.

---

### User Story 3 - Preview shows clearly what will happen (Priority: P1)

Before anything is written, the user previews the import and sees, in a readable layout, a summary
(rows read, headers matched, key fields, how many items would be created and updated, and where the
rows will land) and every warning and error, each with its line number, field and value when known.

**Why this priority**: The preview is how users catch mistakes before writing hundreds of items,
including sending rows to the wrong place. It is also the only place that shows problems row by
row. Content Search shows it as plain text, which is hard to scan.

**Independent Test**: Preview a CSV for any content type with a date field, where line 3 has a bad
date and the file has an unknown column, with rows spread over two folders. The summary shows the
counts and how many rows go to each folder, the error names line 3 and the date field, and the
warning names the unknown column. Nothing is created.

**Acceptance Scenarios**:

1. **Given** a complete form, **When** the user clicks Preview, **Then** the dialog shows a loading
   state until the preview is ready, and no content is created.
2. **Given** the preview is ready, **When** the user reads it, **Then** it shows a summary with
   rows read, headers matched, key fields used, and how many items will be imported (created plus
   updated, the split shown on hover).
3. **Given** the preview is ready, **When** the user reads the summary, **Then** it shows where the
   rows will land: how many rows go to each site/folder (for example
   "//demo.dotcms.com/news/, 12 rows"), including rows going to the content type's default
   site/folder because the CSV has no site/folder column. When no row goes to the folder the Drive
   is showing, the preview says so.
4. **Given** the preview has errors, warnings or info notes, **When** the user reads them, **Then**
   they are shown as separate, clearly distinguished groups (Errors, Warnings, Info, in that order)
   with their counts, each listed in line-number order, and each entry shows its line number, field
   and offending value when the result includes them.
5. **Given** a group has no entries, **When** the user reads the preview, **Then** that group is not
   shown; with no entries at all, no box is shown.
6. **Given** the preview shows groups, **When** the user reads it, **Then** all of them start
   closed, each can be expanded and collapsed on its own, and the whole preview scrolls with a
   single scrollbar however many messages there are.
7. **Given** the preview is ready, **When** the user changes any form input or the file, **Then**
   the preview is discarded and the user must preview again before importing.
8. **Given** the preview is ready, **When** the user cancels it, **Then** they return to the form
   with their inputs kept, and no content is created.
9. **Given** the preview has failed rows and at least one row to create or update, **When** the user
   clicks "Import Valid Rows", **Then** the import is allowed, as in Content Search: the dialog warns
   how many rows will be skipped, and the user confirms before it starts.
11. **Given** the preview has no row to create or update, **When** the user reads it, **Then**
   Import is disabled and the preview says there is nothing to import.
10. **Given** the preview has no errors, **When** the user clicks Import, **Then** the import starts
   after the same confirmation Content Search asks for.

---

### User Story 4 - Download a sample CSV (Priority: P2)

Users who don't know the expected columns download a sample CSV for the selected content type,
fill it in and import it. The file is the same one Content Search's import offers today.

**Why this priority**: It saves guessing column names, but users who already have a file don't need
it.

**Independent Test**: Pick any content type and click "Download CSV File". The CSV that downloads
is the same one Content Search's import produces for that type.

**Acceptance Scenarios**:

1. **Given** no content type is picked, **When** the user looks at the dialog, **Then** no sample
   download is offered.
2. **Given** a content type is picked, **When** the user clicks "Download CSV File", **Then** the
   same sample CSV Content Search's import produces for that type downloads.

---

### User Story 5 - Failures are reported and the user can retry (Priority: P2)

When the preview or import can't run (the content type or language no longer exists, the file is
empty or unreadable, the server fails), the user sees what went wrong and can fix the form or the
file and try again.

**Why this priority**: Without it a failure leaves the user with a blank dialog or a toast that
doesn't say what to fix.

**Independent Test**: Preview with an empty CSV. The dialog shows an error explaining the file has
no data rows, the form is still filled in, and replacing the file lets the user preview again.

**Acceptance Scenarios**:

1. **Given** the preview fails, **When** the dialog shows the failure, **Then** it shows the
   server's error message and the form stays editable with the user's inputs kept.
2. **Given** the user confirmed the import, **When** the import can't be started, **Then** the
   dialog stays open, shows the error, and keeps the user's inputs.
3. **Given** the import started, **When** it fails part way or entirely, **Then** the status toast
   reports the failure with the server's message and the created, updated and failed counts.
4. **Given** a failure was shown, **When** the user changes inputs or replaces the file and
   previews again, **Then** the new preview runs normally.

---

### Edge Cases

- **Closing during the preview.** Allowed; nothing is created.
- **No content type to import into.** Since Import CSV is always offered, a user with write
  permission on no content type can open the dialog. Content Type then shows that there is nothing
  they can import into, and no preview can start.
- **Two tabs on different sites.** Each tab's import resolves in-row references (such as File and
  Image field values) against the site that tab's Drive is browsing, because the site is sent with
  the request, not taken from the shared server session.
- **CSV without a site/folder column.** Rows go to the content type's default site/folder, as in
  Content Search, and the preview says so.
- **Empty site/folder cell.** The row is an error, as in Content Search.
- **A unique value repeated in the file.** The later row is an error, and counted as failed.
- **Key fields matching more than one item.** A row that sets a unique field is an error, since it
  would give the same value to several items, unless the field is unique per site and the items are
  on different sites.
- **A language that doesn't exist** in a multilingual row is a row error.
- **Rows with a folder that doesn't exist.** The row is an error, as in Content Search: the
  preview names the line and the site/folder value, and the import skips it.
- **Very large files.** No new size limit; the server's existing upload limit applies. The status
  toast keeps showing the import as running for as long as it takes.
- **Per-row action column.** A CSV may name a workflow action per row; legacy honors it over the
  form's action, and so does this import.
- **Identifier column.** A CSV with an `Identifier` column updates the matching content, as in
  legacy.
- **Permissions per row.** Rows the user can't create in their target folder, or can't run the
  action on, show up as row errors in the preview and are counted as failed in the summary.
- **Encoding.** Files are read as UTF-8.

## Requirements *(mandatory)*

### Terms

- **Preview**: a dry run that reads the whole CSV with the chosen options and reports what would
  happen, without writing anything.
- **Key fields**: fields used to find existing content to update instead of creating new content.
- **Multilingual file**: a CSV where each row carries its own language in `languageCode` and
  `countryCode` columns.
- **Status toast**: the Drive's persistent notice that upload and folder copy already use. It shows
  an indefinite loading state while a run is in progress, a summary when it ends, and is restored
  after a reload or after coming back to the Drive.
- **Working language**: the language the Drive's language filter is set to. When it holds no single
  language, the default language.

### Functional Requirements

- **FR-001**: Content Drive's Upload control MUST always be available, whatever the user's
  permissions on the current folder, and MUST always offer "Import CSV".
- **FR-002**: Upload MUST offer the asset and file upload options only when the user can upload
  into the current folder. In a folder that pins a default file type, Upload MUST offer that type
  and "Import CSV" instead of opening the file picker straight away.
- **FR-003**: "Import CSV" MUST open a dialog containing Content Type, Language, Workflow Action,
  Key Fields (labelled "Match existing content by"), a CSV file picker and, once a content type is picked, a sample CSV download.
- **FR-004**: Content Type MUST use the shared single-select content type selector, which loads
  content types page by page and searches them on the server. It MUST list only the content types
  the user has write permission on, excluding Host, as Content Search's import does. The server MUST
  provide that list, paged and searchable, leaving out the types the caller names; the Drive names
  Host. When the Drive is filtered by exactly one type the user can write to, Content Type MUST be
  prefilled with it.
- **FR-005**: Language MUST list every language plus a "Multilingual file" option, MUST be
  prefilled with the working language, and the chosen language MUST always be sent to the import
  (never left empty).
- **FR-006**: Workflow Action MUST list exactly the actions Content Search's import offers for the
  selected content type and user, using the endpoint Content Search already calls, leaving out
  actions without a save step, and MUST be required.
- **FR-007**: Key Fields MUST list only the selected type's indexed fields that can be used as keys
  (no relationship, file, image or layout fields). Non-indexed fields MUST NOT be shown. Unique
  fields MUST come first and be marked as unique. No key field MUST be picked by default.
- **FR-008**: Changing the content type MUST reset the workflow action and key fields.
- **FR-009**: Preview MUST NOT be disabled. When the user clicks it with content type, language,
  workflow action or file missing, or with a multilingual file and no key field, no preview MUST
  start and the form MUST show a clear message on each input that needs attention.
- **FR-010**: The file picker MUST only accept `.csv` files. A file of another kind dropped onto it
  MUST be refused with a message naming it, keeping the CSV already chosen.
- **FR-011**: The preview MUST say when no row goes to the folder the Drive is showing. (Changed in
  manual testing: the form no longer explains placement, because the preview shows it for the
  actual file. See the 2026-11-30 session.)
- **FR-012**: Preview MUST run the import without writing anything and show a summary (rows read,
  headers matched, key fields, and items that will be imported, created plus updated, with the
  split on hover), then errors, warnings and info
  notes, in that order, as separate groups with counts. Each entry MUST show its line number, field
  and value when known; the same problem (same code, field and value) on several lines MUST be
  shown once, naming all its lines. Each group MUST be collapsible on its own and start closed; a group with no
  entries MUST NOT be shown. The preview MUST scroll as a whole, with a single scrollbar.
- **FR-013**: The preview summary MUST show where the rows will land: the number of rows per
  site/folder, computed the same way the import places them, including rows that go to the content
  type's default site/folder.
- **FR-014**: Warnings and errors in the preview MUST be listed in ascending line-number order.
  Messages without a line number MUST come first.
- **FR-015**: The preview MUST be shown with the Drive's own visual components, not as plain text.
- **FR-016**: Any change to the form or the file after a preview MUST discard it and require a new
  preview before importing.
- **FR-017**: Import MUST use exactly the file and options of the last preview.
- **FR-018**: Import MUST be allowed whether or not the preview has errors, as in Content Search,
  as long as at least one row would be created or updated; otherwise it MUST be disabled. When rows
  failed, the dialog MUST warn how many will be skipped and ask the user to confirm.
- **FR-019**: Once the import has started, the dialog MUST close and the import MUST run in the
  background. The status toast MUST show it running with an indefinite loading state, through the
  same mechanism upload and folder copy use, and MUST be restored after a reload or after leaving
  the Drive and coming back.
- **FR-020**: When the import ends, the status toast MUST show a summary with the created, updated
  and failed counts, and the server's message when the import failed.
- **FR-021**: When an import ends while the user is in the Drive, the listing MUST refresh.
- **FR-022**: When the preview fails, or the import can't be started, the dialog MUST show the error
  and keep the form editable with the user's inputs, so the user can retry by submitting again.
- **FR-023**: The import endpoint MUST accept an optional site. When sent, it MUST be used wherever
  the import uses the session's site today (resolving in-row references such as File and Image
  field values); it MUST NOT change where rows are placed. Content Drive MUST always send the site
  it is browsing. When no site is sent, the endpoint MUST behave as today. A site that doesn't
  exist or that the user can't read MUST be refused.
- **FR-024**: The sample CSV MUST come from the server endpoint Content Search's import already
  downloads its CSV template from, so both offer the same file. That endpoint refuses users who
  can't read the content type.
- **FR-025**: The sample CSV download MUST only be offered once a content type is picked.
- **FR-026**: The import endpoint's documentation MUST state that leaving `language` out, or sending
  `-1`, means a multilingual file, MUST describe the new site parameter, and the generated API
  description MUST be updated.
- **FR-027**: Dropping a `.csv` onto the Drive MUST keep uploading it as a file, as today.
- **FR-028**: All new visible text MUST be translatable, reusing Content Search's existing
  translation keys where the meaning is the same.

### Key Entities

- **Import request**: content type, language (or multilingual), workflow action, key fields, CSV
  file, site.
- **Import run**: a running or finished import, identified by the server's job, with its final state
  (succeeded or failed). The browser remembers the runs it started so the status toast can be
  restored.
- **Preview result**: summary counts (rows read, to create, to update), where rows will land (rows
  per site/folder), and lists of info, warning and error messages, each with
  line number, field and value when known.
- **Import summary**: created, updated and failed counts, and the server's message when it failed.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A user can import a CSV into any content type they can write to without leaving
  Content Drive.
- **SC-002**: For the same CSV and options, the preview reports the same counts, warnings and errors
  as Content Search's preview.
- **SC-003**: In every preview, warnings and errors appear in ascending line-number order.
- **SC-004**: A user can keep working in the Drive while an import runs, and after a reload still
  sees the import running and, when it ends, its summary. (Not for an import that ends during the
  reload itself, or whose completion event is missed; see the known limitation in the 2026-11-30
  PR review session.)
- **SC-005**: Every failed preview, failed start or failed import tells the user the server's error;
  no failure ends with a blank or stuck dialog or a toast with no message. (A failed import whose
  completion event is missed is the known limitation recorded in the 2026-11-30 PR review
  session.)
- **SC-006**: In two tabs browsing different sites, each import resolves File and Image references
  against its own tab's site, and rows land where Content Search would place them.
- **SC-007**: The sample CSV downloaded from the Drive is identical to the one Content Search
  produces for the same content type.

## Legacy Considerations *(dotCMS-specific — mandatory)*

- **Existing behavior touched**: Content Search's import (the legacy Struts flow and its JSP
  screens) is the reference. It is not changed or removed. The server's REST import, which already
  powers both validation and import as background jobs, is reused and gains an optional site
  parameter. The importer itself gets the fixes listed in the 2026-11-30 session (message levels,
  and errors for cases it reported wrongly), which Content Search's import shares. The job queue
  wakes an idle worker when a job is created, for every queue (see the 2026-11-30 PR review
  session). The sample CSV comes from the CSV template endpoint next to it, which Content Search's
  import also downloads from. The Drive's Upload control
  changes: it is always available and becomes a menu in every folder.
- **Backward-compatibility expectations**: Content Search's import keeps working, with the
  importer fixes above: some messages change level, and a few rows that were imported wrongly or
  failed silently are now reported as errors. Callers
  of the REST import that don't send a site keep today's behavior; its documentation of `language`
  is corrected. Uploading files from Upload, and drag and drop in the Drive, keep working as today
  for users who can upload into the folder.
- **Known related decisions**: Import is one half of the Drive's import/export epic (#37928); the
  export (#37900) writes CSVs this import must read back. The status toast and its restore after a
  reload already exist for upload and folder copy, and import plugs into them. The plan phase will
  consult `dotCMS/platform-adrs`.

## Assumptions

- The server import runs as a background job and keeps its result; the toast's summary is read
  from there, including after a reload.
- Where rows will land is worked out by the server during the preview, using the same placement
  logic as the import. The preview result doesn't carry it today, so the server adds it.
- Language stays in the form even though the developer's description didn't mention it, because the
  import always needs one, and leaving it out silently turns on multilingual mode.
- Out of scope: importing by drag and drop (see Clarifications), cancelling a running import, a full
  row-by-row report after the import, targeting the current folder, checking who owns an import job on the job endpoints (to be filed separately), a "recent
  imports" page, and export (#37900).
