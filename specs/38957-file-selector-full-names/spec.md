# Issue Resolution Specification: Legacy "Select a file" dialog cuts file names to 30 characters

**Feature Branch**: `issue-38957-file-selector-full-names`

**Created**: 2026-12-22

**Status**: Draft

**Type**: Issue / Bug Resolution

**Related GitHub Issue**: [#38957](https://github.com/dotCMS/core/issues/38957) (customer report: Freshdesk #41860)

**Input**: User description: "Show full file names in the legacy (Dojo) \"Select a file\" dialog instead of cutting them to 30 characters; scope limited to the legacy dialog."

## Problem Statement *(mandatory)*

When users pick a file or image for a content item in the legacy content editor, the
"Select a file" dialog cuts every name longer than 30 characters down to its first 27
characters followed by `...`. There is no hover tooltip, so the rest of the name cannot be
seen anywhere in the dialog.

Customers who name related documents with long shared prefixes (for example
`ProgrammaPensione_SupplementoNotaInformativa_072026_prot.pdf` and
`ProgrammaPensione_DocumentoRegimeFiscale_072026_prot.pdf`) end up with rows that look the
same or nearly the same, so users cannot reliably tell which file they are attaching. Site
Browser shows the full names, so the same files carry different names depending on where
the user looks.

**Severity / Impact**: Medium. Enterprise customer, reported after upgrading from 5.1.6 to
Evergreen. Their 5.1.6 install carried a one-off hotfix that removed the cut (commit
`dd4c2ea`, never merged into a release line), so for them this is a regression. Every user
who attaches files with names over 30 characters through the legacy editor is affected,
every time. Risk: the wrong document attached to content.

## Reproduction *(mandatory)*

**Environment**: Latest Evergreen (`main` at `720d3977ad`), local Docker dev instance, any
browser. Content type with a File or Image field edited in the **legacy** content editor.

**Steps to Reproduce**:

1. Upload file assets to one folder with names of 29, 30, 31, 34, 56, 60 and 113 characters
   (lengths include `.pdf`), including two names that share their first 27 characters.
2. Open a content item of a type with a File or Image field in the legacy editor.
3. Click the field's browse button to open "Select a file", and navigate to the folder.
4. Look at the Name column in list view; hover a name. Switch to grid view and hover a card.

**Expected Behavior**: Every name is shown in full in list view. Long names without spaces
wrap inside the Name column instead of pushing the other columns out of view. The full name
is available on hover in both views.

**Actual Behavior**: Names of 29 and 30 characters show in full. Names of 31 characters or
more show as their first 27 characters plus `...` (for example
`TestDoc_Over31_XXXXXXXXXXXX...`, `ProgrammaPensione_Supplemen...`), and two names sharing
their first 27 characters look identical. Hovering shows nothing.

**Reproducibility**: Always, for any title longer than 30 characters.

## Scope of Investigation *(mandatory)*

- **Affected area**: Legacy admin UI: the Dojo `dotcms.dijit.FileBrowserDialog` widget used to
  pick files in the legacy content editor.
- **Suspected surface**: Front-end only, legacy Dojo JavaScript and its stylesheet. No Java
  (`com.dotcms.*` or `com.dotmarketing.*`) and no REST change.
  - `dotCMS/src/main/webapp/html/js/dotcms/dijit/FileBrowserDialog.js`
  - `core-web/libs/dotcms-scss/jsp/scss/backend/dot-admin/components/_file-selector-tree.scss`,
    compiled into the committed `dotCMS/src/main/webapp/html/css/dijit-dotcms/dotcms.css`
    (Nx target `dotcms-scss:publish`).
- **Entry points that open this dialog** (all get the change; only displayed text differs):
  `FileSelector.js`/`.jsp` (Image and File fields), `edit_field_js.jsp`,
  `edit_contentlet.jsp` (including the WYSIWYG image and link pickers),
  `view_workflow_task.jsp`, `file_browser_field_render_old.vtl`,
  `redirect_custom_field_old.vtl`.
- **Related known decisions**: The cut was added in 5.1.0 (#15800, commit `b66f566`) with the
  only stated reason "avoid long words that break the column width"; it was kept through
  #17833 (display-only cut) and the 5.3.0 redesign (#18363). No ADR is known to cover it.

## Root-Cause Hypothesis

Confirmed by a local spike on 2026-12-22 (not merged; kept as a git stash):

- `_selectFolderCallback()` builds the display data with `name: shortenString(asset.title, 30)`
  and `title: shortenString(asset.title, 30)` (`FileBrowserDialog.js` lines 331 and 337).
  `shortenString()` in `util.js` keeps 27 characters and appends `...`. This is the whole cut.
- The name cell in `detailsRowTemplate` is `<td … nowrap>` (line 82) with no `title`
  attribute (line 85); `cardTemplate` has no `title` either (line 100).
- Rows are built as an HTML string with `dojo.replace(template(data), data)` (line 339), which
  inserts values **without escaping**. The 30-character cut has been incidentally limiting how
  much markup a title can carry; showing full titles removes that limit, so escaping is part of
  the fix, not optional.

## Fix Scope & Non-Goals *(mandatory)*

**In scope**:

- Show the full asset title in the legacy dialog's list view (remove both
  `shortenString(asset.title, 30)` calls), leaving the original asset values untouched.
- Let long names wrap inside the Name column with a width cap, so Description, Mod. User and
  Mod. Date stay in view. Styling goes in `_file-selector-tree.scss` as a class (not inline),
  with `dotcms.css` regenerated and committed.
- Add a `title` tooltip with the full name in list view and on grid-view card labels.
- HTML-escape the title before it is inserted into the row and card HTML (covers both element
  text and quoted attribute values).

**Explicitly out of scope / non-goals**:

- **The new Edit Content asset picker** (`dot-asset-picker` / `dot-folder-list-view`). `main`
  already wraps names to two lines there, opt-in via the `wrapLabels` input
  (commit `832c961a26`, from #38965). See open question 5.
- `shortenString()` in `util.js`: not changed; it has 7 other call sites under
  `dotCMS/src/main/webapp`.
- Other screens that show file names (Site Browser, the field's "Info" panel, the selected-file
  input on the field).
- Any change to how the selected asset is resolved, stored or linked.
- Any backend, REST, database, index or configuration change.

## Regression Risk *(mandatory)*

- **Blast radius**: Every entry point listed above opens the same widget, so all of them get
  the new display. Selection is unaffected: the click handler receives the original asset
  object (`FileBrowserDialog.js` lines 372–378 → `_assetSelected()`), not the display data. The
  spike confirmed the File field still receives the exact file picked. Layout risk is limited
  to the dialog's Name column and grid-card labels.
- **Backward compatibility**: Display-only. No change to field values, stored paths, image
  `/dA/` URLs or WYSIWYG links. Not rollback-unsafe: no DB schema, index mapping or API
  contract change; reverting the JS/CSS restores the old display.
- **Data considerations**: None. Titles that already contain HTML markup will now show as
  literal text instead of (partially) rendering — intended.

## Acceptance & Verification *(mandatory)*

- **AC-001**: In list view, file names of any length appear in full; no `...` is added by
  JavaScript. Names of 29 and 30 characters still show as before.
- **AC-002**: Names with no spaces of 50–120+ characters wrap inside the Name column; the
  Description, Mod. User and Mod. Date columns (including the time) stay fully visible at
  common window widths (1280px and 1440px at minimum).
- **AC-003**: In grid view, the full name is available on hover (`title`) and cards keep their
  current size and layout.
- **AC-004**: A title containing HTML (for example `Test <b>bold</b> name`) appears as literal
  text in list view, grid view and the tooltip; no markup is rendered and no script runs.
- **AC-005**: Selecting a file still returns the correct asset from every entry point: Image
  field, File field, WYSIWYG image, WYSIWYG link, workflow task screen.
- **AC-006**: No change outside the legacy dialog: the new Edit Content asset picker, Content
  Drive and other screens look and behave as before.
- **Verification method**:
  - Automated: a Playwright test under `core-web/apps/dotcms-ui-e2e/` that opens the legacy
    "Select a file" dialog and asserts AC-001, AC-002 (no clipped text, other headers visible),
    AC-003 (`title` attribute) and AC-004 (literal text, no `<b>` element). No automated test
    covers this dialog today, and there is no JS unit-test harness for `html/js`; whether the
    e2e suite can reach the legacy editor is confirmed in the plan. If it cannot, the plan must
    say so and why (TDD gate), and AC-001–AC-005 are verified manually.
  - Manual: the reproduction steps above with the same test files, in list and grid view, plus
    a selection from each entry point in AC-005, before and after the change.

## Assumptions

- The customer uses the legacy content editor (their screenshots show the legacy dialog), so
  fixing the legacy dialog resolves their report.
- The asset `title` is the value shown in the Name column; for file assets it defaults to the
  file name. Changing a file's Title changes what the dialog shows (confirmed in the spike).
- "Full name visible in the list" is satisfied by wrapping; a hover tooltip alone is not
  enough (customer requirement on Freshdesk #41860).

## Spike Findings (verified on 2026-12-22)

A throwaway local change on top of `main` (`720d3977ad`), tested in the legacy dialog with
the reproduction files:

- Removing `shortenString(asset.title, 30)` made every name show in full, including a
  113-character name; selecting a file still attached the correct asset (confirmed through
  the field's Info panel: file name, title, identifier and path all matched).
- Removing `nowrap` and adding `overflow-wrap: anywhere` was **not enough** on its own: the
  table grew the Name column to fit the 113-character name on one line and pushed Mod. Date
  partly off screen. Capping the name's width (`max-width: 40vw`, inline for the spike) made it
  wrap onto two lines with every column fully visible.
- With escaping, a title of `<b>bold</b> name` showed as literal text in the dialog.
- In grid view, card labels still end in `...` from the existing CSS ellipsis on `.label`, but
  the new `title` tooltip showed the full name.

## Open Questions for Reviewers

1. **Wrap or resizable column?** The spike validated a capped wrap. A resizable or expandable
   Name column was suggested in the team discussion; it avoids taller rows but is more work
   and adds state (does the width persist?). Recommendation: capped wrap.
2. **Where and how big is the cap?** The spike used `max-width: 40vw` inline. The fix needs a
   class in `_file-selector-tree.scss`; should the cap be relative to the window (`vw`), to the
   table (percentage width on the Name column), or a fixed `rem` value?
3. **Escape Description and Mod. User too?** They go through the same unescaped
   `dojo.replace()` path. The 30-character cut never applied to them, so this would be
   hardening rather than part of the reported bug. Recommendation: escape every value inserted
   into the template, since the helper is already there.
4. **Grid view labels:** is CSS ellipsis plus a hover tooltip acceptable on cards (current
   proposal, cards keep their size), or should card labels wrap too?
5. **New Edit Content picker:** `main` already wraps names to two lines and then clips
   (`line-clamp-2`, commit `832c961a26`). Is two lines enough for very long names, or should a
   separate follow-up issue cover showing them in full there? The customer does not use that
   picker, so it is not part of this fix.
