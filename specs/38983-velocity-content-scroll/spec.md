# Feature Specification: Cursor-based content search in Velocity

- **Feature Branch**: `issue-38983-velocity-content-scroll-spec`
- **Issue**: [#38983](https://github.com/dotCMS/core/issues/38983)
- **Created**: 2026-12-11
- **Status**: Draft
- **Type**: New Feature

## User Scenarios & Testing

### User Story 1 - Walk a large content result set (P1)

A template author uses `$dotcontent.scroll(query, batchSize, sort)` in a `#foreach` to build a sitemap without paging by offset or fetching the whole result set at once.

1. Given 40,000 matching pages, when the author iterates with a batch size of 500, then the loop sees every eligible page once, in the requested order, as ordinary Velocity content items.
2. Given a query matching both public and restricted content, when an anonymous visitor renders the template, then only content visible to that visitor in the current rendering context is returned.

### User Story 2 - Stop a search safely (P1)

A template author can leave the loop early without keeping a search open.

1. Given an active search, when iteration finishes, the template breaks out of the loop, or rendering fails, then no cursor from that render remains open.
2. Given a failure after the first batch, when the template requests more results, then the render reports a failure rather than returning a successful partial sitemap.

### Edge Cases

- No matches produce an empty iteration.
- Invalid batch sizes are rejected before opening a search.
- A historical Time Machine render is rejected rather than silently reading current content.

## Requirements

- **FR-001**: The scroll method MUST return a single-pass sequence of content items for one render. It MUST fetch results in bounded batches without advancing by numeric offsets or exposing search-engine cursor IDs to templates.
- **FR-002**: The method MUST apply the existing content-query defaults and read permissions for the current user and rendering context. A blank sort MUST use `moddate desc`, matching existing Velocity pagination.
- **FR-003**: Batch sizes MUST be between 1 and 1,000 inclusive. Other sizes MUST be rejected before a cursor is opened.
- **FR-004**: The render MUST own the cursor and release it no later than render teardown, even if iteration ends early, is abandoned, or fails. Templates MUST NOT be responsible for closing cursors. Search failures MUST NOT look like an empty successful result.
- **FR-005**: Existing `$dotcontent.pullPagenated` and `$dotcontent.pullPerPage` behavior MUST remain unchanged.

## Success Criteria

- **SC-001**: A fixed 40,000-item result set is traversed exactly once per eligible item with a batch size of 500 and without holding all results at once.
- **SC-002**: An anonymous render returns zero restricted items, and normal completion, early exit, and render failure leave zero open cursors from the render.

## Legacy Considerations

- This is an opt-in addition to Velocity content search. Existing templates keep their offset-based behavior and do not need migration.

## Assumptions

- The cursor is local to one Velocity render; continuation across HTTP requests and historical Time Machine searches are out of scope.
- This feature does not generate a static sitemap, stream the rendered XML, or change cache policy.
