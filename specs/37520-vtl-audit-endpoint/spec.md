# Feature Specification: Velocity search-call audit for the OpenSearch migration

**Feature Branch**: `issue-37520-vtl-audit-endpoint`

**Created**: 2026-11-26

**Amended**: 2026-12-07 — the assisted rewrite is dropped (see "Amendment" below)

**Status**: Draft

**Type**: New Feature

**Related GitHub Issue**: [dotCMS/core#37520](https://github.com/dotCMS/core/issues/37520)

**Input**: Issue #37520, the decisions agreed with the developer on 2026-11-26, and the amendment
of 2026-12-07: `$estool.esSearch` / `esRaw` keep working after the migration through a
compatibility layer (#38914), so this feature keeps only the read-only audit, which reports what
that layer does not cover.

## Amendment (2026-12-07)

The first version of this spec had two halves: an audit, and a rewrite that changed customer
Velocity from `esSearch` / `esRaw` to `search` / `raw`, with dry run, drafts, bulk publish, revert
and a run record. Review raised that anything requiring an action from the customer or from the
cloud team turns the migration from an image update into a project. Velocity resolves members by
name, not by type, so the deprecated methods can keep working after Phase 3 by returning objects
with the old member names on top of the neutral search. That compatibility layer is tracked in
#38914.

With it, most customer code needs no change, and the rewrite half is dropped: Stories 2–5 and
FR-010 to FR-024 and FR-027 to FR-029 are removed, and nothing in this feature writes. Requirement
numbers that remain are unchanged so existing references stay valid. What remains is the audit,
whose job changes: it no longer prepares a rewrite but reports, before Phase 3, the uses the
compatibility layer cannot serve. Those uses do not fail in Phase 3; they render less, silently,
which is why they have to be found before rather than reported by a visitor after.

## Context

Customers moving from Elasticsearch to OpenSearch 3 have Velocity code that calls the two
deprecated search methods, `$estool.esSearch(...)` and `$estool.esRaw(...)`. The compatibility
layer (#38914) keeps that code working for the members it covers: iterating results, totals,
hits, each hit's id, score and source, `took`, terms aggregations, and `$item.map`. Some members
cannot be served yet (for example `maxScore`, shard information, hit versions and highlights, which
wait for #38766), and some never will (the old `toString()` used as JSON, suggestions walked as an
object, code that depends on the Elasticsearch type). A template that reads one of those will
render without that value after Phase 3, with no error.

Finding them by hand is not realistic:

- The code is spread across several stores, and only the file assets are something a person
  could search: templates and containers kept in the database, Velocity files kept as file assets
  or as DotAssets, Velocity inside content type field definitions, and Velocity inside the
  parameters of workflow action steps (FR-001 lists them all).
- Whether a use is covered depends on what the template reads from the result, through variables,
  loops, member chains and includes — not on the presence of the call alone.

This feature gives support one restricted, read-only report that finds every call, follows what is
read from its result, and lists the uses that will not render the same, with their exact location.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Find every place that will render differently (Priority: P1)

A migration operator (a CMS administrator who also holds the migration support role) asks for an
audit before moving reads to OpenSearch. They get one report listing every occurrence of the
deprecated calls across every store, each marked as compatible (renders the same through the
compatibility layer) or at risk (with the member and the reason), with enough information to find
it in the admin UI without database access.

**Why this priority**: It turns a silent loss of content after Phase 3 into a short worklist before
it. It is the whole feature.

**Independent Test**: Load a fixture containing one occurrence per rule in each store, request the
audit, and check that every occurrence is reported with its location, rule and classification, and
that nothing in the installation changed.

**Acceptance Scenarios**:

1. **Given** a template stored in the database whose header calls `$estool.esRaw(` and reads only
   covered members, **When** the operator requests the audit, **Then** the report lists it with
   store "database template", the template id and title, the part of the template it is in
   (header), the line, the rule, and "compatible".
2. **Given** a file container under `/application/containers/` and a scripting endpoint under
   `/application/apivtl/` that use the deprecated calls, **When** the audit runs, **Then** each is
   reported by its site and CMS path, never by its location on disk.
3. **Given** a template and a content type widget that both do
   `#dotParse('/application/vtl/x.vtl')`, **When** the audit runs, **Then** findings inside `x.vtl`
   are reported once, linked to both the template and the widget that include it.
4. **Given** a workflow action with a Velocity script step that calls `$estool.esSearch(`,
   **When** the audit runs, **Then** it is reported with the workflow scheme, the action id and the
   action name.
5. **Given** an installation that no longer calls the deprecated methods, **When** the audit runs,
   **Then** it reports zero findings.
6. **Given** any audit request, **When** it completes, **Then** no object in any store has a new
   version and no stored code differs from before.
7. **Given** a template whose draft no longer calls `$estool.esSearch(` but whose published version
   still does, **When** the audit runs, **Then** it is reported as "converted, publish pending",
   never as clean.
8. **Given** a template whose result is read through a member the compatibility layer does not
   serve (for example `$results.hits.maxScore`), **When** the audit runs, **Then** the finding is
   "at risk" and names the member and the reason.

---

### User Story 6 - Restricted access (Priority: P1)

The tool reads customer code, so only users who are CMS administrators **and** members of the
migration support role — the same gate as the existing migration readiness report — may use it.

**Why this priority**: Security requirement; it must hold from the first release.

**Independent Test**: Call the audit as an anonymous user, a non-admin with the role, an admin
without the role, and an admin with the role.

**Acceptance Scenarios**:

1. **Given** an anonymous caller, **When** they call the audit, **Then** they are refused as
   unauthorized and nothing is read.
2. **Given** an authenticated user who is not both CMS administrator and member of the migration
   role, **When** they call the audit, **Then** they are refused as forbidden and nothing is read.
3. **Given** an admin holding the migration role, **When** they call the audit, **Then** it is
   served.

### Edge Cases

- A template has both a compatible and an at-risk use: both are reported, each with its own line.
- A result variable is reassigned or reused under the same name for another value in the same
  file: what is read from it cannot be attributed safely, so the use is at risk.
- A result left in a variable that the including code can read, stored in a property or map key,
  or passed to a macro or another tool: what is read from it cannot be followed, so the use is at
  risk.
- A file asset `.vtl` exists in several languages: each language version is audited independently.
- The same widget file is included from many content types: it is reported once and every
  including widget points to the same finding.
- The deprecated calls appear only inside Velocity comments (`##` or `#* *#`): reported as
  informational, only when requested.
- An include whose path is computed at render time (for example `#dotParse($path)`): reported as
  "include not resolvable"; the files themselves are still audited on their own (FR-001c).

## Requirements *(mandatory)*

### Functional Requirements

**Scope of the audit**

- **FR-001**: The audit MUST read Velocity from every store that holds it: (a) templates in the database —
  body, header, footer and head code; (b) containers in the database — code, pre-loop, post-loop,
  and the per-content-type code of each container; (c) every `.vtl` and `.vm` file asset in any
  folder of any site, plus any other file asset that some include from any store resolves to
  (for example an `.html` partial pulled in with `#parse`) — not only file templates (`/application/templates/`), file containers
  (`/application/containers/`), theme shells and scripting endpoints (`/application/apivtl/`), but
  also shared includes such as `/application/vtl/` and any other location; a file container alone
  keeps its code in several files (container code, pre-loop, post-loop, default and one per
  content type) besides its metadata file; (d) content type field definitions that
  hold Velocity (widget code, the widget pre-execute code, and custom fields); (e) the parameters
  of workflow action steps that evaluate Velocity — the Velocity script step, and also the steps
  whose parameters are rendered as Velocity (e-mail, notifications, comment, set value, move
  content, send form e-mail); (f) `.vtl` files stored as the binary of a DotAsset (a content item
  whose only field is a file), which have no folder path and are included with
  `#dotParse("/dA/<id>")` — identified in findings by content id and title; and any binary
  field of any content, of any type and file name, that an include resolves to statically through
  `/dA/<id>/<field>` — identified by content id, title and field.
- **FR-002**: The audit MUST NOT treat the template's visual layout definition or a container's
  content query as code.
- **FR-003**: Includes (`#parse`, `#dotParse`) are followed for attribution, not for discovery:
  since every `.vtl` and `.vm` file and every include target is audited on its own (FR-001c and
  FR-001f), a finding inside an included
  file MUST list every object that includes it — template, container, widget, custom field or
  workflow step, from any store — whether the include names a folder path or a `/dA/` DotAsset
  reference. An include whose path is computed at render time MUST be reported as "include not
  resolvable".
- **FR-003a**: For templates, containers, file assets and DotAssets the audit MUST inspect both the draft
  (working) and the published (live) version. An object whose draft no longer has a finding but
  whose published version still does MUST be reported as "converted, publish pending" — never as
  clean.
- **FR-004**: Each finding MUST carry: the store, the object type, the object id, a human-readable
  name or CMS path (site + path for files — never a disk path), the part of the object (column,
  field or parameter), the line number, the rule, and whether it is compatible or at risk, with
  the reason when at risk. For templates, containers, file assets and DotAssets it MUST also carry
  whether the object is locked, by whom and since when (content type fields and workflow steps
  have no lock), so support knows who is editing it.
- **FR-004a**: The audit MUST allow filtering the report to locked objects only.
- **FR-005**: The audit MUST be strictly read-only: it creates no version, writes no code, and
  stores nothing.

**Rules**

- **FR-006**: Classification is driven by an equivalence table that lists **every public member**
  of the old result types — the `esSearch` result, the `esRaw` response, their hits collection,
  each hit, each contentlet item, and the `took` duration — with every form in which Velocity can
  write it (property and getter forms, e.g. `$r.took` and `$r.getTook()`), and classifies it as
  either (a) covered: the compatibility layer (#38914) returns, under the same name, a value that
  renders the same text, behaves the same for every member and operation the template applies to
  it (comparison, arithmetic, iteration, further calls) and has the same evaluation behavior; or
  (b) not covered, with the reason shown to the operator and, when it is waiting for the neutral
  types, the issue tracking it (#38766). No old member may be left unclassified. A member that is
  merely close (same idea, different result in some case) is not covered. Coverage can depend on
  what the template does with the value, so a member is classified per use. For a member that has
  a neutral replacement, the row also names it, as guidance for code migrated by hand to
  `search` / `raw`; that guidance does not affect the classification.
- **FR-007**: A call MUST be classified compatible only when **every** member read from its
  result, its hits and its items is covered for the way it is used. Any use of a member that is
  not covered makes the finding at risk and names that member. In addition, the following are
  always at risk: rendering the whole response as text (the old `toString()` was the engine JSON;
  flagged as the highest-risk finding because a consumer expecting JSON silently receives something
  else), unless the compatibility layer reproduces that JSON; any traversal of suggestions, unless
  the layer serves the old shape; and any result whose uses cannot be followed (FR-008).
- **FR-007a**: The audit MUST report, per member that is not covered, how many findings use it, so
  the gaps can be closed in order of real use (#38766).
- **FR-008**: A use MUST only count as compatible when everything read from the result is
  provably within the same piece of code. A result that leaves it — left set for the code that
  includes it, stored in a property or map key, passed to `#parse`, `#dotParse`, a macro or
  another tool — makes the finding at risk. Any doubt makes the finding at risk.
- **FR-009**: The equivalence table MUST be the single rule source shared with the compatibility
  layer (#38914) and with other migration audits (for example the plugin audit from #37466), not a
  list private to this tool. When the compatibility layer starts serving a member, only its row
  changes, and findings that used it become compatible on the next audit.

**Access**

- **FR-025**: The audit MUST be restricted to users who are CMS administrators **and** members of
  the migration support role, the same gate as the migration readiness report. An unauthenticated
  caller MUST be refused as unauthorized (401) and an authenticated user lacking either role as
  forbidden (403), in both cases before anything is read.
- **FR-026**: Every audit call MUST be written to the security audit log with the user, because it
  reads customer code.

### Key Entities

- **Finding**: one occurrence of a rule in one place — store, object, part, line, rule,
  compatible or at risk with the reason, for files every object that includes them, and for
  versioned objects whether it affects the draft, the published version or both.
- **Equivalence entry**: one public member of an old result type — the forms Velocity can write it
  in, whether the compatibility layer covers it and for which uses, the reason when it does not,
  and its neutral replacement when there is one.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: On the reference fixture (one case per rule in each store of FR-001), the audit
  reports 100% of the planted occurrences with the correct rule, location and classification, and
  zero findings on a fixture that no longer calls the deprecated methods.
- **SC-002**: After an audit, zero objects in any store differ from before.
- **SC-006a**: Every public member of the old result types appears in the equivalence table; a
  fixture using each one is classified exactly as its row says.
- **SC-006b**: Once the compatibility layer ships, every use the audit classifies as compatible
  renders the same output on Elasticsearch through the old types and on OpenSearch through the
  compatibility layer (checked on the reference fixture).
- **SC-007**: 100% of anonymous calls and of calls by users lacking either the admin role or the
  migration role are refused.

## Legacy Considerations *(dotCMS-specific — mandatory)*

- **Existing behavior touched**: None. The audit reads templates, containers, file assets,
  content type field definitions and workflow actions through their existing read paths and
  writes nothing.
- **Backward-compatibility expectations**: Nothing changes for any installation that does not call
  the tool. No schema change, no index mapping change; the endpoint is new and internal.
- **Customer-facing guidance**: the deprecation Javadoc of `esSearch` in `ESContentTool` and the
  migration guide tell customers who migrate by hand to replace `$item.map.fieldName` with
  `$item.fieldName`, which is not the same value (FR-006). Both MUST recommend
  `$item.contentObject.map.fieldName` instead. Whether the deprecated methods stay deprecated for
  removal is decided in #38914, not here.
- **Delivery order**: the audit can ship before the compatibility layer. Until #38914 ships,
  "compatible" means "will render the same once the compatibility layer is in place"; the
  classification is about Phase 3, not about today.
- **Known related decisions**: Same access gate as the migration readiness report
  (`/api/v1/index/migration/readiness`). The equivalence table is shared with the compatibility
  layer (#38914) and the plugin audit (#37466) as one rule source. Precedent for keeping old
  Velocity working instead of asking customers to change it: #36026 (aggregations). The plan
  phase consults `dotCMS/platform-adrs`.

## Assumptions

- The tool is a support/operator tool exposed only through the restricted endpoint; there is no
  admin UI for it in this feature.
- "Provably within the same piece of code" is judged per piece of code (one template part, one
  file, one field, one workflow step); cross-object data flow is never inferred.
- The audit runs synchronously; installations large enough to need background execution are out of
  scope for this feature and would be handled in a follow-up.
- Velocity outside the stores of FR-001 (for example inside plugins or in content field values
  of regular contentlets) is out of scope. So is Velocity sent in a request rather than stored,
  such as the body of `POST /api/vtl/dynamic`: no server-side audit can see it, so "zero findings"
  does not mean such callers are safe. The compatibility layer covers them anyway; only the members
  it does not serve are at risk there.
- Known gap: several members of the old result types have no counterpart on the neutral types yet
  (for example max score, shard and timeout information, document version, hit explanation, and
  highlights on content hits), although OpenSearch returns that data. Capturing them is tracked in
  #38766; each member the compatibility layer starts serving only changes its row in the
  equivalence table (FR-009).
