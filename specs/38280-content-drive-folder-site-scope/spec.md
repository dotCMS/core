# Issue Resolution Specification: Content Drive folder listing shows content from other sites with the same folder path

**Feature Branch**: `issue-38280-content-drive-folder-site-scope`

**Created**: 2026-12-04

**Status**: Draft

**Type**: Issue / Bug Resolution

**Related GitHub Issue**: [#38280](https://github.com/dotCMS/core/issues/38280)

**Input**: User description: "https://github.com/dotCMS/core/issues/38280"

## Problem Statement *(mandatory)*

Inside a folder, Content Drive lists content from **every site that has a folder at the same
path**, not only from the site being browsed. It happens with and without a search term. Search is
where it shows most, because a search inside a folder on one site returns matches from the folder
with the same path on every other site.

Users see, select and act on content that belongs to another site, in a view labeled with the
current one. Per-item permissions still apply, so a user only ever sees content they can read: the
defect is the **scope** of the listing, not access control. Counts and pagination are inflated by
the same foreign rows.

The site root and the "all site content" view are scoped correctly. Only listings inside a folder
are affected.

**Severity / Impact**: High. Any instance with two or more sites that share a folder structure is
affected, which is the normal result of copying a site. Every folder listing and every in-folder
search on such an instance mixes sites.

## Reproduction *(mandatory)*

**Environment**: Latest `main`. Any instance with at least two sites that both have a folder at the
same path containing content (for example after Sites → Copy with "copy everything").

**Steps to Reproduce**:

1. Copy a site that has content in folders, copying everything, so the copy has the same folder
   paths and the same content.
2. Open Content Drive on the original site and open a folder that exists on both sites.
3. Observe the listing.
4. Search for a word that appears in a title inside that folder.
5. Repeat through the API: `POST /api/v1/drive/search` with the folder as the scope, with and
   without `filters.text`.

**Expected Behavior**: The listing, its total count and its pages contain only content whose
folder is the folder being browsed, on the site being browsed. The same holds with a search term.

**Actual Behavior**: Each item appears once per site that has the same folder path. Reported
measurements, on the original site after copying it:

| Request (`POST /api/v1/drive/search`) | Rows from original site | Rows from copied site |
|---|---|---|
| A folder, no search term | 6 | **6** |
| Same folder, search term | 2 | **2** |
| Two other folders, no search term | 3 each | **3 each** |
| Site root, all site content, search term | 8 | 0 |
| Site root only, no search term | 247 | 0 |

**Reproducibility**: Always, whenever another site has a folder at the same path with content in
it.

## Scope of Investigation *(mandatory)*

- **Affected area**: Content Drive listing and search (`POST /api/v1/drive/search`), and the shared
  browser query engine underneath it.
- **Suspected surface**: Modern code only. `com.dotcms.rest.api.v1.drive.ContentDriveHelper`
  (request → `BrowserQuery`) and `com.dotcms.browser.BrowserAPIImpl` / `BrowserQuery` (SQL and
  index query builders). No `com.dotmarketing.*` change is expected.
- **Related known decisions**: An ADR makes the database authoritative for structural criteria
  such as folder and site, and requires the SQL builder and the index-only builder to name the same
  hosts for the same request (quoted in a comment in `BrowserAPIImpl`'s index-only builder). The
  plan consults `dotCMS/platform-adrs` formally.

## Root-Cause Hypothesis

When a folder (not the site root) is selected, `ContentDriveHelper` builds the query with
`ignoreSiteForFolders(true)`. `BrowserAPIImpl` then computes `shouldApplySiteFiltering` as false and
emits no host clause, so the candidate query is constrained only by `id.parent_path = ?`. That
matches the folder **path as text**, which every site with that folder shares. The text search runs
the index over the candidates that query returns, so it inherits the same scope.

The flag was introduced with the Content Drive max-results work (commit `23507e3e754`, issue
#33416) with the comment "allow folder selection without being limited by site filtering". It is
unnecessary for that purpose: `BrowserQuery` already resolves the site from the folder itself
(`folder.getHostId()`) when the parent id is a folder, so the site clause would always name the
folder's own site.

No Content Drive view needs the site clause dropped. The "all site content" view is the only one
that widens the query, and it widens it the other way: it drops the **folder path** clause
(`skipFolder`, set by `ContentDriveHelper.skipsFolderConstraint` at the site root only) and keeps
the site clause. It never sets `ignoreSiteForFolders`; doing so would make it list every site's
content. The folder branch, the only caller of the flag, is reached only inside a folder, where
`browseScope` is not read.

The index-only builder (`buildPureESQuery`, a non-default heuristic) is not affected because it
filters by `conhost` and by the folder's inode (`conFolder`).

**Correction to the issue text**: the legacy browser endpoint (`/api/v1/browser`) does **not** set
`ignoreSiteForFolders`; Content Drive is the only caller that sets it. The legacy endpoint therefore
already applies the site clause inside folders and is not affected by this defect.

## Fix Scope & Non-Goals *(mandatory)*

**In scope**:

- Folder listings in Content Drive are scoped to the folder's own site, in both the database
  candidate query and everything derived from it (rows, total count, per-kind cursors and pages,
  text search, field filters).
- Content Drive stops requesting the site-less folder query: the folder branch of
  `ContentDriveHelper` no longer sets `ignoreSiteForFolders(true)`, so the standard site clause
  (already used by the legacy browser endpoint) applies.
- System Host content inside a folder follows the decision recorded in FR-004 below.

**Explicitly out of scope / non-goals**:

- No change to the site root view or the "all site content" view.
- No change to the legacy browser endpoint (`/api/v1/browser`) or other `BrowserAPI` callers; they
  do not set the flag and keep their current behavior.
- No change to permissions or to how per-item read permission is applied.
- No removal of the public `BrowserQuery.Builder#ignoreSiteForFolders(boolean)` method. If it ends
  up with no caller, it is deprecated, not deleted.
- No change to how subfolders are listed (they already come from the folder itself, not from a
  path match).
- No change to the index-only heuristic beyond keeping it in agreement with the SQL path.

## Functional Requirements

- **FR-001**: A Content Drive request scoped to a folder returns only content whose identifier
  lives on the folder's site and under the folder's path, with or without `filters.text`.
- **FR-002**: Content in a folder with the same path on another site contributes nothing to the
  rows, the total count, or the pagination cursors of that request.
- **FR-003**: Site root and "all site content" requests return exactly what they return today.
- **FR-004**: A folder listing contains only the folder's own site's content. System Host content
  is not part of a folder listing, whether "Show System Host" is on or off; it continues to appear
  at the site root when the toggle is on. This is already what the index-only builder returns (it
  filters by the folder's inode), so the database path and the index-only path agree. Content
  Drive enforces it in code by excluding System Host for every request inside a folder. In
  practice System Host content sits at `/` (checked on a local instance: 105 System Host
  contentlets, all at `/`), but a System Host folder at a site folder's path can be created, and
  the folder query matches by path, so without the exclusion its content would appear in that
  site's folder listing whenever the toggle is on.
- **FR-005**: The legacy browser endpoint's folder listings and searches return exactly what they
  return today.

## Regression Risk *(mandatory)*

- **Blast radius**: Every Content Drive folder listing, its search, its field and workflow filters
  and its counts. The site clause is added to the folder-scoped candidate query, which is the query
  the recent large-folder performance work materializes, so the plan must confirm the added
  predicate keeps that query's plan stable (it narrows the candidate set, so it is expected to help
  rather than hurt). The legacy browser endpoint shares `BrowserAPIImpl` and must not change.
- **Backward compatibility**: No REST contract change: same request and response shapes. Clients
  that relied on seeing other sites' content inside a folder (none intended) will stop seeing it.
  No DB schema or index mapping change, so the fix is rollback-safe.
- **Data considerations**: None. No data is wrong; only the query scope is.

## Acceptance & Verification *(mandatory)*

- **AC-001**: With two sites that share a folder path and both have content in it, a Content Drive
  request for that folder on site A returns only site A's content, and its total count equals the
  number of site A items in that folder. (Reproduction steps 2 to 3.)
- **AC-002**: The same request with a search term that matches items on both sites returns only
  site A's matches. (Reproduction step 4.)
- **AC-003**: Paging through the folder on site A with a page size smaller than the number of items
  never returns a site B item and ends after site A's items.
- **AC-004**: The site root and "all site content" views on site A return the same results as
  before the fix, including with a search term.
- **AC-005**: A folder listing on the legacy browser endpoint returns the same results as before
  the fix.
- **AC-006**: With "Show System Host" on and System Host content present, a folder listing on site
  A contains no System Host content, while the site root listing on site A with the same toggle
  does contain it (FR-004).
- **Verification method**:
  - New methods on the existing `ContentDriveBrowseScopeTest`, whose fixture already has a
    dedicated site, a folder, folder content and a System Host item. The fixture gains a second
    site with a folder at the same path and content in it, removed afterwards. The methods call
    `ContentDriveHelper` for the folder without and with a text filter and with a one-item page,
    and assert on inodes and on whether more content is reported (AC-001 to AC-003, AC-006).
    The class's existing site root and "all site content" tests cover AC-004. A further method
    runs the legacy-style `BrowserAPI` query (no `ignoreSiteForFolders`) on the same data
    (AC-005). The class is already registered in a `MainSuite*`, so no new registration.
  - Manual check of the reproduction in Content Drive on a copied site.

## Assumptions

- The site the user is browsing is always the folder's own site, because Content Drive opens
  folders from the site tree; `BrowserQuery` resolves the site from the folder.
- No supported workflow needs a single folder listing to merge same-path folders across sites.
  Cross-site browsing remains available through the site selector.
