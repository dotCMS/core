# Feature Specification: Skip unchanged identifier updates during content check-in

- **Feature Branch**: `issue-39134-skip-unchanged-identifiers-spec`
- **Created**: 2026-12-22
- **Status**: Draft
- **Input**: [Check-in task #39134](https://github.com/dotCMS/core/issues/39134) · [Content persistence epic #39108](https://github.com/dotCMS/core/issues/39108)

Editing a title or body can rewrite the shared identifier even when the content stays at the same address. The write checks whether the row exists, runs database validation and schedules cache eviction. Editors pay that cost on a single save; imports and Push Publishing repeat it for each existing item.

Skip only the unnecessary identifier save. The content edit itself must still take effect.

## User Scenarios & Testing

### 1. Edit content without moving it (P1)

An editor changes only the body of an existing item. The working content reflects the edit, but the identifier row is not rewritten. The same rule applies to an in-place draft, a new version of an existing item and an update received through import or Push Publishing.

**Independent check:** Record writes to the item's identifier across a content-only check-in. Verify the edited value and the expected working version after commit. Comparing column values alone cannot detect a redundant write.

### 2. Change an address or schedule (P1)

Moving a page from site A to site B at the same path must update the site. Moving folders, changing a page URL or renaming a file must update the address. Setting, changing or clearing a publish or expire date must still work without a move.

**Independent check:** Warm the identifier cache, change the address or schedule, then read it from a separate request after commit. A conflicting destination must still fail without changing the original address.

## Requirements

- **FR-001:** For an existing identifier with unchanged site, parent path and asset name, skip the location save and its cache evictions. Do not substitute another database lookup just to decide whether to write.
- **FR-002:** A site change counts even if the URI is identical. Preserve case-sensitive name changes, root-folder moves, destination permissions, file validation, path uniqueness and cache invalidation on actual changes.
- **FR-003:** Keep schedule changes independent of location changes. Preserve publication timing, cache consistency after commit and reindexing of affected versions.
- **FR-004:** Preserve content versioning, workflow, language and variant behavior, and transaction rollback. Do not mutate a shared cached identifier when nothing changed.

## Success Criteria

- **SC-001:** A content-only check-in of an existing item issues zero identifier writes and no identifier existence query for the skipped save. Show before/after SQL counts for the same edit, including a repeated save.
- **SC-002:** A real move or rename resolves at the new address after commit. Repeating it causes no further location write. A rejected move leaves the prior address intact.
- **SC-003:** A date-only edit persists the requested dates without an extra location write. A future version stays unpublished until due.

## Legacy Considerations

This covers existing content during check-in, not every caller of the shared identifier writer. New identifier creation, deterministic ID generation, general PostgreSQL upserts, schema changes, index policy and bundle transaction boundaries are out of scope. Keep the existing safeguards for missing base types and stale cache entries on real updates.

Related work: [PostgreSQL writers #38832](https://github.com/dotCMS/core/issues/38832) and [scheduled publishing and identifier cache consistency #38802](https://github.com/dotCMS/core/issues/38802).
