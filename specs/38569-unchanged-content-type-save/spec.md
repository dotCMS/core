# Issue Resolution Specification: Do not reindex unchanged content types

**Created**: 2026-12-01

**Status**: Draft

**Type**: Issue / Bug Resolution

**Related GitHub Issue**: [#38569](https://github.com/dotCMS/core/issues/38569)

## Problem Statement

Saving an unchanged content type can queue a reindex of every item of that type and advance its modification date. An incremental push can then ship the type as if it changed. A receiver that already has the same definition saves it again and can queue another full-type reindex.

**Impact**: The issue reports that a routine push reindexed about 236,000 File Assets on a production receiver and overloaded search. The receiver-side path also does unnecessary work when an unchanged type is included deliberately.

## Reproduction

**Environment**: A sender and HTTP receiver with the same content type, at least one item of that type, and a previously successful push. Inspect reindex queue entries before the worker consumes them.

1. On the sender, save the type with the same definition, fields, field variables, and permission inheritance.
2. Compare its persisted modification date and the reindex work for that type before and after the save.
3. Push a single item of that type with its dependencies. Inspect the manifest for the unchanged type.
4. Explicitly include the unchanged type in a push. Compare the receiver's modification date and reindex work.

**Expected**: The unchanged save does not advance the modification date or queue a type-wide reindex. It does not make a previously pushed type eligible as a changed dependency. An explicitly included identical type also does not trigger a type-wide reindex on the receiver.

**Current behavior**: The shared save persists the type and resets permission references, which enqueues a reindex for its content. The receiver uses the same save path.

**Reproducibility**: Source path verified; production impact is reported in the issue. No new runtime run.

## Scope of Investigation

- **Affected area**: Existing content-type saves through the authoring API and Push Publishing receiver.
- **Suspected surface**: `com.dotcms.contenttype.business` and the receiver's `ContentTypeHandler`, with legacy permission/indexing consequences. ADR and legacy impact review follow spec approval.

## Root-Cause Hypothesis

The save path treats any existing type as changed. It persists the type before determining whether its effective definition differs and resets permission references on every existing-type save.

## Fix Scope & Non-Goals

**In scope**:

- An unchanged effective definition does not advance the type's modification date or enqueue a type-wide reindex, on the authoring or receiving side.
- Genuine changes still persist. Changes that affect indexing, such as indexed-field changes and permission inheritance changes, retain their indexing behavior.
- A no-op type save must not swallow a separate bundled change: workflow assignments, system-action mappings, and pending folder defaults still apply when required.

**Out of scope**:

- A blanket skip for matching asset IDs, timestamps, or inodes; optimization of other receiver handlers.
- Repeated bundle ingestion ([#35041](https://github.com/dotCMS/core/issues/35041)), confirmed asset history ([#38822](https://github.com/dotCMS/core/issues/38822)), and search-cache invalidation after reindex batches.

## Regression Risk

- A false no-op could lose field or field-variable changes, permission inheritance updates, or scheduled-publishing changes. An omitted field list or variable list must retain its existing meaning.
- Compare the effective receiver definition, not a raw sender payload: receiver site/folder resolution and existing field identity rules still apply. Preserve authorization, validation, and genuine-change side effects.
- No change to the bundle format or public API is required by the spec.

## Acceptance & Verification

- **AC-001**: A no-op authoring save preserves the stored modification date and creates no type-wide reindex work. It does not make the type newly eligible as an incremental dependency.
- **AC-002**: An explicitly pushed type that matches the receiver leaves the receiver's modification date unchanged and creates no type-wide reindex work. A workflow-only change in the same push still applies.
- **AC-003**: An indexing-relevant change persists and continues to queue reindex work.
- **Verification**: After spec approval, add focused integration coverage for the unchanged save, receiver import, and one real indexing change. Obtain developer approval and observe the regression checks fail before implementation.

## Assumptions

- “Unchanged” means equivalent persisted behavior, not just matching IDs or timestamps.
- The reindex queue is the regression signal; timing a production-sized import is not required to show this fix works.
