# Feature Specification: Skip unchanged tree and page placement writes

- **Feature Branch**: `issue-38832-tree-upserts-spec`
- **Created**: 2026-12-01
- **Status**: Draft
- **Type**: Write optimization
- **Input**: Replace delete-and-reinsert writes for content relationships and current page placements with upserts that skip unchanged rows. Related task: [#38832](https://github.com/dotCMS/core/issues/38832).

## User Scenarios & Testing

### User Story 1 - Save content relationships without rewriting them (Priority: P1)

Saving a relationship creates it when missing and changes its order when needed. Repeating the same save does not rewrite it.

**Why this priority**: Single and bulk saves both replace existing rows even when their order is unchanged.

**Independent Test**: Save a new relationship, change its order, and repeat the same save through each writer. Inspect the persisted relationship and verify that the repeat leaves its row version unchanged.

**Acceptance Scenarios**:

1. **Given** a missing relationship or a different stored order, **When** it is saved, **Then** exactly one row exists with the requested order.
2. **Given** a stored relationship with the requested order, **When** it is saved again, **Then** no row is deleted, inserted, or updated.
3. **Given** a batch repeats the same key, **When** it is saved, **Then** the last occurrence wins. If a write fails, none of the batch's changes persist.

### User Story 2 - Save page placements without rewriting them (Priority: P1)

Saving a placement changes only that placement and does not rewrite it when order and styling are unchanged.

**Why this priority**: Unnecessary writes also occur when editors save page placements, including personalized placements and variants.

**Independent Test**: Save a placement alongside one sharing its page, container instance, and content but using a different personalization or variant. Change the first placement's order or styling, then repeat the save and verify the other placement is untouched.

**Acceptance Scenarios**:

1. **Given** a new placement or changed order or styling, **When** it is saved, **Then** the requested state is stored without deleting the row being updated or changing any other placement.
2. **Given** a placement with the requested order and equivalent styling, **When** it is saved again, **Then** the placement row is not rewritten.

### Edge Cases

- A missing style and a cleared style compare as absent; a change to or from absent styling is saved.
- An empty relationship batch remains a no-op.

## Requirements

### Functional Requirements

- **FR-001**: The two relationship writers and the current placement writer MUST insert missing rows, update changed rows in place, and leave unchanged rows untouched.
- **FR-002**: Relationship identity MUST remain child, parent, and relation type. Placement identity MUST also distinguish the container instance, personalization, and variant.
- **FR-003**: The relationship batch MUST retain last-occurrence-wins behavior and all-or-nothing persistence.
- **FR-004**: The placement save MUST preserve existing page timestamp, reference-count cache, and page cache behavior, even when the placement row is unchanged.

### Key Entities

- **Content relationship**: A parent–child link identified by its relation type, with a stored order.
- **Page placement**: A content item in a page's container instance for a personalization and variant, with order and styling.

## Success Criteria

### Measurable Outcomes

- **SC-001**: Each in-scope save writes zero target rows for identical data and writes one target row for each missing or changed key.
- **SC-002**: Repeated keys in a relationship batch produce one row per key with the last requested value; a failed batch persists zero changes.
- **SC-003**: A placement save leaves all other personalization and variant rows untouched.

## Legacy Considerations

- **Existing behavior touched**: Single and batch relationship saves (`TreeFactory.saveTree`, `TreeFactory.insertTrees`) and keyed placement saves (`MultiTreeAPIImpl._dbUpsert`).
- **Backward-compatibility expectations**: No schema, API, or migration changes. Legacy `MultiTreeFactory`, plain `insertTree`, and collection-level replacement are out of scope.
- **Known related decisions**: Preserve the relationship batch behavior added to prevent duplicate links during drag-and-drop ([#36976](https://github.com/dotCMS/core/issues/36976)).

## Assumptions

- Skipping a row write does not skip existing application-level side effects.
