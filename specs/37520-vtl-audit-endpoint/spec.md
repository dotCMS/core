# Feature Specification: Velocity search-call audit and assisted rewrite for the OpenSearch migration

**Feature Branch**: `issue-37520-vtl-audit-endpoint`

**Created**: 2026-11-26

**Status**: Draft

**Type**: New Feature

**Related GitHub Issue**: [dotCMS/core#37520](https://github.com/dotCMS/core/issues/37520)

**Input**: Issue #37520 plus the decisions agreed with the developer on 2026-11-26: a bulk publish
step guarded against later edits, revert that also covers already-published runs, a way to list
past runs so a lost run id is never fatal, a persistent run record, and opt-in rewriting of the
stores that have no versions.

## Context

Customers moving from Elasticsearch to OpenSearch 3 must find and rewrite every piece of Velocity
code that calls the two deprecated search methods, `$estool.esSearch(...)` and
`$estool.esRaw(...)`. Today that is entirely manual and it is the hardest part of the migration to
do alone, for two reasons:

- The code is spread across several stores, and only the file assets are something a person
  could search: templates and containers kept in the database, Velocity files kept as file assets
  or as DotAssets, Velocity inside content type field definitions, and Velocity inside the
  parameters of workflow action steps (FR-001 lists them all).
- The failure arrives late and the obvious fix fails silently. The deprecated calls keep querying
  Elasticsearch, which dual-write keeps current, so these templates keep working through Phase 2.
  Once the migration completes (Phase 3) they fail the page render — or, if support enabled
  `FEATURE_FLAG_OPEN_SEARCH_LEGACY_ES_SEARCH_RETURNS_NULL` to buy time, they return nothing and the
  page silently renders less. A hand rewrite has its own silent traps: after the rename,
  `$item.map.field` resolves to nothing and `toString()` stops producing JSON, with no error
  either way.

This feature gives support and administrators one restricted tool that finds that code, explains
what has to change, rewrites the mechanical part on request without touching the live site, and
can undo what it did.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Find every place that will break (Priority: P1)

A migration operator (a CMS administrator who also holds the migration support role) asks for an
audit before moving reads to OpenSearch. They get one report listing every occurrence of the
deprecated calls and their dependent usages, across every store, each with enough information
to find it in the admin UI without database access.

**Why this priority**: Knowing what breaks is the value on its own — it turns a page failure that
would only show up once the migration completes into a worklist before it. Everything else builds on it.

**Independent Test**: Load a fixture containing one occurrence per rule in each store, request the
audit, and check that every occurrence is reported with its location and rule and that nothing in
the installation changed.

**Acceptance Scenarios**:

1. **Given** a template stored in the database whose header calls `$estool.esRaw(`, **When** the
   operator requests the audit, **Then** the report lists it with store "database template", the
   template id and title, the part of the template it is in (header), the line, the rule, and
   "auto-rewritable".
2. **Given** a file container under `/application/containers/` and a scripting endpoint under
   `/application/apivtl/` that use the deprecated calls, **When** the audit runs, **Then** each is
   reported by its site and CMS path, never by its location on disk.
3. **Given** a template and a content type widget that both do
   `#dotParse('/application/vtl/x.vtl')`, **When** the audit runs, **Then** findings inside `x.vtl`
   are reported once, linked to both the template and the widget that include it.
4. **Given** a workflow action with a Velocity script step that calls `$estool.esSearch(`,
   **When** the audit runs, **Then** it is reported with the workflow scheme, the action id and the
   action name.
5. **Given** an installation already converted, **When** the audit runs, **Then** it reports zero
   findings.
6. **Given** any audit request, **When** it completes, **Then** no object in any store has a new
   version and no stored code differs from before.
7. **Given** a template whose draft was already converted by a run but whose published version
   still calls `$estool.esSearch(`, **When** the audit runs, **Then** it is reported as "converted,
   publish pending", never as clean.
8. **Given** a template whose result is read through a member with no neutral equivalent (for
   example `$results.hits.maxScore`), **When** the audit runs, **Then** the finding is manual and
   names the member and the reason it has no equivalent.

---

### User Story 2 - Preview and apply the mechanical rewrite without touching the live site (Priority: P1)

The operator first asks for a dry run and reads the exact changes the tool would make. They then
run the rewrite for real. Every versioned object gets a new draft (working) version containing the
rewritten code; nothing is published, so visitors keep seeing the current site — except for
never-published files the site already serves from their draft, which the dry run and the
manifest flag as "goes live on apply". The operator
receives a run id and a manifest of everything that was changed.

**Why this priority**: The rewrite removes most of the manual work, and doing it as drafts is what
makes it safe to run on a production installation.

**Independent Test**: Run the dry run on the fixture and confirm nothing changed; run the real
apply and confirm every rewritable versioned object has a new draft with the expected code, its
published version is unchanged, and the pages render byte-for-byte as before.

**Acceptance Scenarios**:

1. **Given** the fixture, **When** the operator requests a dry run, **Then** the response contains,
   per object, the exact before/after text of each change, and no object in any store changes.
2. **Given** the fixture, **When** the operator applies the rewrite, **Then** each versioned object
   with an auto-rewritable finding has a new draft version, its published version is unchanged, and
   the response carries a run id and the manifest.
3. **Given** a template whose `esSearch` result variable is passed into a `#parse`, `#dotParse` or
   macro, **When** the rewrite is applied, **Then** that template is reported and left untouched.
4. **Given** findings for `toString()` used as JSON or for `maxScore`, **When** the rewrite is
   applied, **Then** those lines are never modified.
5. **Given** an installation on which the rewrite was already applied, **When** it is applied
   again, **Then** nothing is written and no run with changes is recorded.
6. **Given** an apply is running, **When** a second apply, publish or revert is requested,
   **Then** it is refused as a conflict naming the run in progress, and nothing is written by it.

---

### User Story 3 - Publish the run's drafts in one step (Priority: P2)

After reviewing the drafts, the operator publishes them all at once by run id instead of opening
every object. Only drafts that are still exactly what the run wrote are published; anything someone
edited in the meantime is listed back for manual handling, so a bulk publish never pushes an
unreviewed change live.

**Why this priority**: Without it, an installation with dozens of affected templates needs dozens
of manual publishes. It is a convenience on top of Story 2, not a precondition.

**Independent Test**: Apply on the fixture, edit one of the drafts by hand, publish by run id, and
confirm every other object is published while the edited one is reported and stays unpublished.

**Acceptance Scenarios**:

1. **Given** an applied run whose drafts were not edited since, **When** the operator publishes the
   run, **Then** every draft the run wrote becomes the published version.
2. **Given** an applied run where one object's draft was edited after the apply, **When** the
   operator publishes the run, **Then** that object is not published and is returned as "modified
   after apply — publish manually", and the rest are published.
3. **Given** a run that was reverted, **When** the operator tries to publish it, **Then** the
   request is refused and nothing is published.
4. **Given** a partially applied run, **When** the operator publishes it, **Then** only the objects
   the run actually wrote are published.
5. **Given** a run that rewrote a container whose draft author is not the operator, **When** the
   operator publishes the run, **Then** the published container's last editor is still that
   author, never the operator.
6. **Given** a run that rewrote a template using a never-published container that is either not
   in the run or was edited after the apply, **When** the operator publishes the run, **Then**
   neither that container nor the template is published, and the template is returned as "publish
   manually", naming that container.

---

### User Story 4 - Undo a run, even after it was published (Priority: P1)

If something renders wrong after the rewrite, the operator reverts the run by its id and every
object returns to its state before the apply. For objects that have no versions of their own
(content type fields and workflow actions), the code is restored from the copy kept in the run
record. If the run had been published, the published version is restored too.

**Why this priority**: Being able to undo is the condition for being allowed to run the rewrite at
all on a customer installation.

**Independent Test**: Apply on the fixture (including opted-in content type and workflow targets),
publish, revert, and confirm every object's draft and published code equals what it was before the
apply.

**Acceptance Scenarios**:

1. **Given** an applied but unpublished run, **When** the operator reverts it, **Then** every
   versioned object's draft code equals its pre-apply code and its published version is unchanged.
2. **Given** an applied and published run, **When** the operator reverts it, **Then** both the
   draft and the published code of every object equal their pre-apply code.
3. **Given** a run that rewrote a content type field and a workflow action, **When** it is
   reverted, **Then** both hold exactly their pre-apply code, taken from the run record.
4. **Given** an object edited by someone after the apply, **When** the run is reverted, **Then**
   that object is not overwritten and is reported as "modified after apply — revert manually"
   (FR-021).
5. **Given** a run already reverted, **When** revert is requested again, **Then** nothing changes
   and the response says the run is already reverted.

---

### User Story 5 - Recover a lost run id (Priority: P2)

The operator lost the run id returned by the apply. They list past runs, newest first, see when
each ran, who ran it, how many objects it touched and whether it is applied, published or
reverted, and open the full record of any run.

**Why this priority**: The run id is the handle for publish and revert; for unversioned objects the
run record is the only backup. Losing access to it must never mean losing the ability to undo.

**Independent Test**: Apply twice with different scopes, restart the server, list runs and open
each one, and confirm both are present with correct state and full manifests.

**Acceptance Scenarios**:

1. **Given** two past runs, **When** the operator lists runs, **Then** both appear newest first
   with run id, date, user, number of objects and state.
2. **Given** a run id, **When** the operator opens it, **Then** the full manifest is returned.
3. **Given** a server restart or a request served by another node of the cluster, **When** runs
   are listed, **Then** the same runs are returned.

---

### User Story 6 - Restricted access (Priority: P1)

The tool reads and rewrites customer code, so only users who are CMS administrators **and**
members of the migration support role — the same gate as the existing migration readiness report —
may use any part of it.

**Why this priority**: Security requirement; it must hold from the first release.

**Independent Test**: Call every operation as an anonymous user, a non-admin with the role, an
admin without the role, and an admin with the role.

**Acceptance Scenarios**:

1. **Given** an anonymous caller, **When** they call any operation of the tool, **Then** they are
   refused as unauthorized and nothing is read or written.
2. **Given** an authenticated user who is not both CMS administrator and member of the migration
   role, **When** they call any operation of the tool, **Then** they are refused as forbidden and
   nothing is read or written.
3. **Given** an admin holding the migration role, **When** they call any operation, **Then** it is
   served.

### Edge Cases

- A template has both an auto-rewritable finding and a report-only finding: the rewritable lines
  are rewritten, the report-only lines are left as they are and stay in the report.
- An `esSearch` result variable is reassigned or reused under the same name for another value in
  the same file: the rewrite of `.map.` uses cannot be attributed safely, so the finding is
  report-only.
- An object is locked by anyone, including its own last editor, when the rewrite is applied: it is skipped and reported as
  not written, with who holds the lock and since when, and the run continues with the others. It
  is only unlocked and rewritten when the request names it in the explicit unlock list (FR-029).
- An object becomes locked between the dry run and the apply: it is skipped exactly as above.
- The apply fails half-way (e.g. one save throws): objects already written stay in the manifest so
  they can be reverted; the run is marked as partially applied.
- A file asset `.vtl` exists in several languages: each language version is audited and rewritten
  independently.
- The same widget file is included from many content types: it is rewritten once and every
  including widget points to the same finding.
- The deprecated calls appear only inside Velocity comments (`##` or `#* *#`): reported as
  informational, never rewritten.
- An object was deleted between the apply and a revert: revert reports it as missing and continues.
- A content type field or workflow action is listed as an explicit target but has no finding:
  nothing is written for it.
- An include whose path is computed at render time (for example `#dotParse($path)`): reported as
  "include not resolvable"; the files themselves are still audited on their own (FR-001c).
- A request is retried or double-submitted while its first copy is still applying: the copy is
  refused as a conflict (FR-014a), so no second manifest can record already-rewritten code as the
  "previous" code.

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
  `/dA/<id>/<field>` — identified by content id, title and field. These follow the same write
  rules as DotAssets.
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
  (working) and the published (live) version. An object whose draft is converted but whose
  published version still uses the deprecated calls MUST be reported as "converted, publish
  pending" — never as clean.
- **FR-004**: Each finding MUST carry: the store, the object type, the object id, a human-readable
  name or CMS path (site + path for files — never a disk path), the part of the object (column,
  field or parameter), the line number, the rule, and whether it is auto-rewritable or manual.
  For templates, containers, file assets and DotAssets it MUST also carry whether the object is locked, by
  whom and since when (content type fields and workflow steps have no lock).
- **FR-004a**: The audit and the dry run MUST allow filtering the report to locked objects only, so
  the operator knows before applying which objects will be skipped and who holds them.
- **FR-005**: The audit MUST be strictly read-only: it creates no version, writes no code, and
  records no run.

**Rules**

- **FR-006**: Rewriting is driven by an equivalence table that classifies **every public member**
  of the old result types — the `esSearch` result, the `esRaw` response, their hits collection,
  each hit, and each contentlet item — into either (a) a neutral equivalent, with every form in
  which Velocity can write the old member (property and getter forms, e.g. `$r.took` and
  `$r.getTook()`) and its replacement, or (b) "no equivalent", with the reason shown to the
  operator. No old member may be left unclassified. A replacement counts as an equivalent only if
  it returns the same value, renders the same text, behaves the same for every member and
  operation the template applies to it (comparison, arithmetic, further calls), and has the same
  evaluation behavior; a replacement that is merely close (same idea, different result in some
  case) is "no equivalent". Equivalence can depend on what the template does with the value, so a
  member is classified per use: a `long` and an `int` holding the same count print, compare and
  add up the same in Velocity, but a method called on the value can differ (`$r.count.equals(5)`
  is false for the `long` and true for the `int`), so such a use, or passing the value to a macro
  or tool, is manual. Known
  equivalents include `$estool.esRaw(` → `$estool.raw(`, `$estool.esSearch(` →
  `$estool.search(`, `took` → `took` unchanged (see below), `hits.getAt(n)` → `hits.hits.get(n)`, `count` →
  `hits.hits.size()` (the number of index hits — not `size()`, which counts only the items that
  could be loaded), and `$item.map.field` → `$item.contentObject.map.field` /
  `$item.getStringProperty('f')` → `$item.contentObject.getStringProperty('f')` (the same stored
  value as before — not `$item.field`, which may evaluate Velocity inside the value and returns
  objects for categories, files and other field types). `took` keeps its name: #38766 adds to the
  neutral response a `took` that prints exactly like the old duration (`12ms`, `1.5s`) and exposes
  `millis`, so `$r.took` and `$r.took.millis` render the same after the rewrite. `tookInMillis` is
  NOT an equivalent of `took`: it is a bare number and prints `12` where the old one printed `12ms`.
  Rewriting is always subject to FR-008.
- **FR-007**: An `esSearch` or `esRaw` call MUST only be rewritten when **every** member read from
  its result, its hits and its items has a neutral equivalent in the table. Any use of a member
  with no equivalent makes the whole finding manual and names that member. In addition, the
  following are always manual and NEVER rewritten: `toString()` on a search response used as JSON
  (flagged as the highest-risk finding because it fails silently); any traversal of suggestions,
  whose shape changed; any `esSearch` whose result variable, or a loop variable over it, is passed
  to `#parse`, `#dotParse` or a macro, or otherwise used outside the file.
- **FR-007a**: The audit MUST report, per member with no equivalent, how many findings use it, so
  the gaps in the neutral types can be closed in order of real use (tracked in #38766).
- **FR-008**: A rewrite MUST only be applied when every affected usage is provably local to the
  same piece of code. Any doubt makes the finding manual.
- **FR-009**: The equivalence table MUST be the single rule source shared with other migration
  audits (for example the plugin audit from #37466), not a list private to this tool. Adding a
  member to the neutral types MUST only require changing its row from "no equivalent" to its
  replacement; a later apply then converts the findings that became rewritable (FR-014).

**Dry run and apply**

- **FR-010**: A dry run MUST return, per object, the exact before/after text of every change it
  would make, and MUST write nothing and record no run.
- **FR-011**: Apply MUST write templates, containers, file assets and DotAssets only as a new draft (working)
  version and MUST NOT publish anything. The new draft MUST be a distinct version: an ordinary
  draft save by the same user overwrites the current draft in place, keeping its version identity,
  and because apply saves as the previous author (FR-012a) it would always hit that case. Apply MUST
  therefore use a save that always creates a new version, while keeping the author and the
  published version unchanged.
- **FR-011a**: Some never-published files are rendered from their draft even on the live site,
  so rewriting the draft changes what visitors get immediately: a file asset included by path, and
  a DotAsset included by version (`/dA/<inode>`), both fall back to the draft when there is no
  published version. A DotAsset included by its content id (`/dA/<id>`) does not — on the live
  site it is not found at all, so rewriting it changes nothing visitors see. Objects that do fall
  back are rewritten by default like any other, since the rewrite only applies equivalents, but
  the dry run and the manifest MUST flag each of them as "goes live on apply", naming the include
  that makes it live, and the run report MUST list them separately. Their revert is likewise
  immediate.
- **FR-012**: Apply MUST write only through the product's normal save paths so caches and
  generated Velocity files are invalidated exactly as for a manual edit; it MUST NOT write files
  directly to disk.
- **FR-012a**: Apply and revert MUST save each version with the author that version had before,
  never as the operator: apply saves the rewritten draft as the author of the draft it read, and
  revert restores the draft and the published version each with its own original author — the
  two can differ — including when a version is rebuilt from the manifest copy. The last editor decides what the object's code may
  do: templates and containers are rendered with their last editor's rights to restricted view
  tools (such as `$sql`, `$filetool`, `$dotsecrets`), and a scripting endpoint only executes, and
  only reads the secrets, its last editor is entitled to. Saving as the operator, a CMS
  Administrator, would grant code the operator never reviewed rights it did not have; keeping the
  last editor changes nothing but the rewritten lines. Because the CMS history attributes the
  version to the previous editor, every such save MUST leave evidence of who really made it: the
  run manifest records the operator per object, and the security log gets one entry per object
  saved this way, naming the operator, the user recorded as author, the object, the version
  written and the run id. This is in addition to the per-operation entry of FR-026. If the
  previous last editor no longer exists, is inactive, or can no longer save the object, apply
  MUST NOT fall back to saving as the operator: it skips the object and reports it with the
  reason.
- **FR-013**: Content type fields and workflow action steps have no draft/published split — saving
  them changes the live site immediately. Apply MUST NOT write them unless the request names them
  explicitly in a target list; without that list they are report-only.
- **FR-014**: Apply MUST read and rewrite from the current draft (working) version, and MUST be
  idempotent measured on that version: applying when no draft has a remaining auto-rewritable
  finding writes nothing and records no run with changes. A published version that is still old
  while its draft is converted is a pending publish (FR-003a), not something to rewrite again.
  Before every write — a new draft, a content type field or a workflow step parameter — apply
  MUST verify atomically that the object is still the one it read (same version where there is
  one, and same content); if an ordinary CMS save changed it in between, apply MUST NOT write that
  object and MUST report it as a conflict. This matters most for fields and workflow steps, which
  have no draft and no history: an overwritten edit there would be lost for good. FR-014a serializes only the tool's own
  operations; this check covers edits made through the CMS.
- **FR-014a**: Only one writing operation (apply, publish or revert) MAY run at a time across the
  whole cluster. A writing request received while another is running MUST be refused as a conflict
  (409) naming the run in progress, without writing anything.
- **FR-015**: Apply MUST return a run id and the run's manifest.

**Run record (manifest)**

- **FR-016**: For every object touched, the manifest MUST record: the object identity and name,
  the rules applied; the draft and the published version that were current before the apply
  (recording explicitly when there was no published version); the version the apply wrote; and a
  fingerprint of the content it wrote. The fingerprint is needed because a draft can be edited in
  place without changing its version identity (a same-user draft save keeps the inode). It MUST
  also record the operator, the author of the pre-apply draft and of the pre-apply published
  version, and the user the new version was saved as (FR-012a). For every object it
  MUST store the full previous code — of the pre-apply draft and, when different, of the pre-apply
  published version. For content type fields and workflow action steps that copy is the only one
  that will exist; for versioned objects it is needed because the pre-apply versions stop being
  draft or published once the run is applied and published, and can then be deleted (the weekly
  old-version cleanup removes content versions that are neither working nor live, and versions can
  also be deleted by hand), which would leave nothing to revert to.
- **FR-017**: Run records MUST be persisted durably: they survive restarts and are visible from
  every node of a cluster.
- **FR-017a**: Run records MUST live in storage dedicated to this tool and readable only through
  it. They MUST NOT be stored in the generic system key-value table, because (a) every key there
  becomes a configuration property of the installation, (b) its entries are edited and deleted
  through the generic system-table endpoint and the maintenance JVM-info view, so an
  administrator working on unrelated settings could delete the only backup of unversioned code by
  accident, and (c) the whole table is loaded into memory on first access, which happens at boot because the
  configuration reads it.
- **FR-018**: Each run MUST record its state (applied, partially applied, published, reverted),
  its date and the user who ran it.

**Publish**

- **FR-019**: Publishing a run MUST publish, for each versioned object in its manifest, the draft
  the run wrote — and only if the object's current draft still has both the version identity and
  the content fingerprint recorded by the apply, verified atomically at publish time. Objects
  edited after the apply, including edits that kept the same version identity, MUST NOT be
  published and MUST be returned as "modified after apply — publish manually".
- **FR-019a**: Each object MUST be published as the user the run saved its draft as (FR-012a),
  never as the operator. Publishing a container records the publisher as the last editor of its
  draft, so publishing as the operator would grant the code an administrator's rights exactly as
  saving as the operator would. If that user may not publish the object, it is not published and
  is returned as "publish manually" with the reason. The security log records the operator and
  the user used, as for apply.
- **FR-019b**: Publishing a template also publishes those of its containers that have never been
  published. A template MUST be published by the run only when every container that would go out
  with it is part of the run and has itself passed the FR-019 and FR-019a checks. Otherwise —
  a container outside the run, or one in the run that was edited after the apply, skipped, or
  could not be published by its own author — the template is returned as "publish manually",
  naming those containers. Otherwise the template publish would push a container past its own
  checks, and as the template's author instead of the container's.
- **FR-020**: Publishing a reverted run MUST be refused without changes. Publishing a partially
  applied run is allowed and publishes only the objects the run actually wrote.

**Revert**

- **FR-021**: Reverting a run MUST restore each object to its pre-apply state: the draft for
  unpublished runs, and both draft and published version for published runs — restoring the
  published version recorded before the apply, or unpublishing if there was none. When a recorded
  pre-apply version still exists it is restored; when it no longer exists, revert restores the
  previous code from the manifest copy as a new version, saved as in FR-012a. Restoring the
  published version is a publish and follows FR-019a: it is done as that version's original
  author, never as the operator. Content type fields
  and workflow steps are always restored from the manifest copy. "The state the run left" is judged by version
  identity and content fingerprint together. An object whose current state is not the one the run
  left MUST NOT be overwritten and MUST be reported as "modified after apply — revert manually".
  There is deliberately no option to force the revert over later edits: revert undoes what the
  tool did, never what a person did afterwards, and for content type fields and workflow steps a
  forced overwrite would destroy the only copy of that later work.
- **FR-022**: Reverting an already-reverted run MUST change nothing and say so.

**Runs listing**

- **FR-023**: The operator MUST be able to list all runs, newest first, with run id, date, user,
  number of objects touched and state.
- **FR-024**: The operator MUST be able to retrieve the full manifest of any run by its id.

**Access**

- **FR-025**: Every operation (audit, dry run, apply, publish, revert, list runs, read run) MUST be
  restricted to users who are CMS administrators **and** members of the migration support role,
  the same gate as the migration readiness report. An unauthenticated caller MUST be refused as
  unauthorized (401) and an authenticated user lacking either role as forbidden (403), in both
  cases before anything is read or written.
- **FR-026**: Every operation MUST be written to the security audit log with the user. Apply,
  publish and revert also record the run id and the number of objects affected; audit, dry run,
  list runs and read run are logged too, because they read customer code.

**Locks**

- **FR-027**: Apply MUST NOT write an object that is locked by anyone — including the user it
  would save as (FR-012a), who is often the one holding the lock while editing; it skips it and
  returns it with the lock owner and lock date. The only exception is an object named in the
  unlock list (FR-029).
- **FR-028**: A later apply MUST pick up objects skipped for a lock once the lock is released,
  without touching objects already converted (follows from FR-014).
- **FR-029**: Apply MUST accept an explicit list of object ids whose lock it may remove in order to
  rewrite them. Only those objects are unlocked. For each, the manifest and the security audit log
  MUST record that the lock was removed and which user held it.

### Key Entities

- **Finding**: one occurrence of a rule in one place — store, object, part, line, rule,
  auto-rewritable or manual, for files every object that includes them, and for versioned objects
  whether it affects the draft, the published version or both.
- **Equivalence entry**: one public member of an old result type — the forms Velocity can write it
  in, and either its neutral replacement or "no equivalent" with the reason a person is needed.
- **Run**: one apply — run id, date, user, state, and its manifest.
- **Manifest entry**: one object touched by a run — identity, rules applied, draft and published
  version before and the author of each, version written and its fingerprint, operator and the
  user it was saved as,
  whether a lock was removed and from whom, and the full previous code.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: On the reference fixture (one case per rule in each store of FR-001), the audit
  reports 100% of the planted occurrences with the correct rule and location, and zero findings on
  the already-migrated fixture.
- **SC-002**: After a dry run and after an audit, zero objects in any store differ from before.
- **SC-003**: Immediately after an apply, every page of the fixture site renders exactly as before
  the apply (versioned stores only; opted-in unversioned targets change by definition).
- **SC-004**: Publish then revert of a run leaves 100% of touched objects with the same draft and
  published code they had before the apply.
- **SC-005**: A second apply on a converted installation changes zero objects.
- **SC-006**: None of the manual cases (JSON `toString()`, members with no equivalent such as
  `maxScore`, suggestion traversal, results escaping the file) is ever modified by apply.
- **SC-006a**: Every public member of the old result types appears in the equivalence table; a
  fixture using each one is classified exactly as its row says.
- **SC-007**: 100% of anonymous calls and of calls by users lacking either the admin role or the
  migration role are refused, across every operation.
- **SC-008**: An operator who lost the run id can find and revert the run without database access.
- **SC-009**: Before applying, the operator can see 100% of the objects that will be skipped for a
  lock, with the lock owner; no locked object is written, whoever holds the lock, unless it was named in
  the unlock list.

## Legacy Considerations *(dotCMS-specific — mandatory)*

- **Existing behavior touched**: Templates, containers, file assets, content type field
  definitions and workflow actions — all long-standing product areas, some of them legacy. The
  tool only uses their existing save, version and publish paths; it adds no new behavior to them.
- **Backward-compatibility expectations**: Nothing changes for any installation that does not call
  the tool. The tool adds dedicated storage for its run records, which is a database schema change
  — a rollback-unsafe category (`docs/core/ROLLBACK_UNSAFE_CATEGORIES.md`). The practical impact is
  bounded: rolling back to a version without it leaves storage nobody reads, and run records
  created after the upgrade cannot be used to revert from the older version. The generic system
  key-value table was considered to avoid the schema change and rejected (FR-017a). The two
  deprecated methods are scheduled for removal; this tool is the customer's path off them.
- **Customer-facing guidance**: the deprecation Javadoc of `esSearch` in `ESContentTool` and the
  migration guide tell customers to replace `$item.map.fieldName` with `$item.fieldName`, which
  this tool classifies as not equivalent (FR-006). Both MUST be updated to recommend
  `$item.contentObject.map.fieldName`, so customers migrating by hand write what the tool writes.
- **Delivery order**: the read-only audit (Stories 1 and 6) ships first; it needs neither the run
  storage nor the schema change. The rewrite modes (apply, publish, revert, runs) ship after
  #38766, so that the equivalence table is complete when they first write anything.
- **Known related decisions**: Same access gate as the migration readiness report
  (`/api/v1/index/migration/readiness`). Rules come from the customer-facing migration guide's
  template section and the deprecation inventory; they must be shared with the plugin audit
  (#37466) as one rule source. The plan phase will consult `dotCMS/platform-adrs`.

## Assumptions

- The tool is a support/operator tool exposed only through the restricted endpoint; there is no
  admin UI for it in this feature.
- On Elasticsearch, the neutral `search` delegates to the same underlying query as `esSearch`, so
  the rewrite changes only the type of the result, not which content is found.
- Run records are kept indefinitely; deleting old runs is out of scope.
- "Provably local" is judged per piece of code (one template part, one file, one field, one
  workflow step); cross-object data flow is never inferred.
- The audit runs synchronously; installations large enough to need background execution are out of
  scope for this feature and would be handled in a follow-up.
- Velocity outside the stores of FR-001 (for example inside plugins or in content field values
  of regular contentlets) is out of scope. So is Velocity sent in a request rather than stored,
  such as the body of `POST /api/vtl/dynamic`: no server-side audit can see it, so "zero findings"
  does not mean such callers are safe.
- Known gap: several members of the old result types have no counterpart on the neutral types yet
  (for example max score, shard and timeout information, document version, hit explanation, and
  highlights on content hits), although OpenSearch returns that data. Closing them is tracked
  separately in #38766 and does not block the audit; each member added there only changes its
  row in the equivalence table (FR-009). The rewrite modes depend on #38766 for `took` (FR-006)
  and ship after it, so that no use of `took` is left manual.
