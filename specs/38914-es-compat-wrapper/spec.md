# Feature Specification: Keep `$estool.esSearch` / `esRaw` working after Phase 3 through a compatibility wrapper

**Feature Branch**: `issue-38914-es-compat-wrapper`

**Created**: 2026-12-08

**Status**: Draft

**Type**: New Feature

**Input**: GitHub issue dotCMS/core#38914 — "ES→OS: keep $estool.esSearch / esRaw working after Phase 3 through a compatibility wrapper". Also closes #38766 (capture the values the neutral response does not carry yet), delivered in the same PR by decision of 2026-12-08.

**Amended**: 2026-12-10, after the implementation: how the wrapper is built (Context), what the
neutral types may change (FR-013), the warning's scope (FR-014, FR-015), behaviors decided while
comparing both engines (FR-011, Edge Cases), members moved out of "Not covered", the deprecation
note (FR-018), and `$item.map` on the neutral calls' items (FR-020). Needs re-approval.

## Context

Velocity templates, containers and widgets written by customers call `$estool.esSearch(...)` and
`$estool.esRaw(...)`. Both return Elasticsearch types. In Phase 3 of the OpenSearch migration
Elasticsearch is gone, so today both calls fail the page render, or return nothing when support has
turned on the opt-in flag that makes them return `null`. The only way out is for each customer to
rewrite their Velocity, which turns an image update into a project for every customer and for the
cloud team.

Velocity looks members up by name, not by type: `$r.hits.totalHits` works on any object that has a
`hits` member whose value has a `totalHits` member. This feature keeps both calls working after
Phase 3 by returning objects with the **same member names**, filled from the vendor-neutral search
that already runs on both engines. Existing templates keep rendering, with no action from the
customer or from support.

**How the wrapper is built (amended 2026-12-10).** There is no separate layer of compatibility
objects. The neutral search types that `$estool.search` / `raw` already return
(`ContentSearchResults`, `ContentSearchResponse`, the hit list, each hit, aggregations,
suggestions) gain the Elasticsearch member names, and the old calls return those types. In this
spec, "the wrapper" and "the compatibility objects" mean those types serving those names. The
criterion for every difference between engines is **what the template prints**: when an exact
match is impossible, the least disruptive output for existing templates wins.

Some values Elasticsearch returned are not kept by the neutral response today (for example
`maxScore`, shard counts, a hit's `version`, metric aggregation values). This feature also captures
them, on both engines, so the wrapper can serve them. Capturing them later would be costlier: the
read-only audit (#37520) runs on a customer's instance after they upgrade, and a value found missing
there would need a new release before that customer could move to Phase 3.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Existing templates keep rendering after the switch to OpenSearch (Priority: P1)

A customer has pages whose Velocity calls `$estool.esSearch(...)` or `$estool.esRaw(...)` and reads
the usual members: iterates the results, reads `$item.map.title`, prints the total, the hits and
their scores, reads terms aggregations. Their instance moves to Phase 3. The pages render the same
output they rendered on Elasticsearch, and nobody had to edit a template.

**Why this priority**: this is the whole point of the feature. Without it, Phase 3 breaks every page
that uses the old calls, and the migration cannot be rolled out as a routine image update.

**Independent Test**: render a fixture template that uses every covered member on an instance in
Phase 0 (Elasticsearch), capture the output, move the instance to Phase 3 and render it again. The
two outputs are identical, except for relevance scores (`score`, `maxScore`): each engine computes
them its own way, so for those the bar is the same documents in the same relative order.

**Acceptance Scenarios**:

1. **Given** an instance in Phase 3 and a template that calls `$estool.esSearch(query)` and iterates
   the result reading `$item.map.fieldName`, **When** the page renders, **Then** it lists the same
   contents, in the same order, with the same field values it listed on Elasticsearch.
2. **Given** an instance in Phase 3 and a template that reads `$r.hits.totalHits`, `$r.took`,
   `$r.hits.hits`, and `id`, `index`, `score`, `sourceAsMap` on each hit from `$estool.esRaw(query)`,
   **When** the page renders, **Then** each value prints as it printed on Elasticsearch (for
   example `12 hits`, `15ms`); `score` prints in the same format, with the value OpenSearch
   computed.
3. **Given** an instance in Phase 3 and a template that walks a terms aggregation
   (`$r.aggregations.byType.buckets`, `key`, `docCount`, nested aggregations), a top-hits
   aggregation, or reads a metric value (`$r.aggregations.avgPrice.value`), **When** the page
   renders, **Then** it shows the same buckets, hits, counts and values.
4. **Given** an instance in Phase 3 and a template that reads `$r.hits.maxScore`, `$r.timedOut`,
   `$r.totalShards`, or `version` / `explanation` / `innerHits` on a hit (when the query asked for
   them), **When** the page renders, **Then** each prints as it printed on Elasticsearch
   (`maxScore` with the value OpenSearch computed, or `NaN` when there is no score).
5. **Given** an instance in Phase 3, a front-end user without permission on some contents, and a
   template that calls `$estool.esSearch(query)` in live mode, **When** the page renders for that
   user, **Then** it lists exactly the contents the old call listed for the same user, and none of
   the contents the old call hid (no unpublished versions, nothing the user cannot read).
6. **Given** an instance in Phase 3, **When** a template calls `$estool.esSearch` or `$estool.esRaw`,
   **Then** the render never fails because of the call and never receives `null` instead of results.

---

### User Story 2 - Pages that use the old calls are proven on OpenSearch in Phase 2 (Priority: P1)

Phase 2 is where an instance reads from OpenSearch while Elasticsearch is still kept up to date, so
going back to Phase 1 is cheap if something renders wrong. Today the old calls ignore that: in
Phase 2 they still query Elasticsearch directly, so pages that use them meet OpenSearch for the
first time in Phase 3, when going back is expensive. With this feature, an instance entering
Phase 2 serves the old calls through the wrapper by default, so those pages are proven on
OpenSearch along with everything else. If one renders wrong, support turns the wrapper off with
the flag, without leaving Phase 2, while the template is fixed.

**Why this priority**: without it the wrapper's first run on a customer's real templates is the
Phase 3 cutover, which defeats the purpose of Phase 2 for every page that uses the old calls.

**Independent Test**: on an instance in Phase 2, render a fixture page with the flag at its
default and confirm the call is served by the compatibility objects from OpenSearch; set the flag
off and confirm the call queries Elasticsearch as today.

**Acceptance Scenarios**:

1. **Given** an instance in Phase 2 with the flag unset, **When** a template calls
   `$estool.esSearch` / `$estool.esRaw`, **Then** they return the compatibility objects, filled by
   the neutral search (which reads OpenSearch in Phase 2).
2. **Given** an instance in Phase 2 with the flag explicitly off, **When** a template calls them,
   **Then** behavior is exactly today's: the real Elasticsearch types are returned.
3. **Given** an instance in Phase 3, **When** the flag is on, off or unset, **Then** the
   compatibility objects are returned: in Phase 3 the wrapper is the only path.

---

### User Story 2b - Try the wrapper before Phase 2 (Priority: P3)

Support or QA wants to compare pages through the wrapper while the instance still reads from
Elasticsearch (Phases 0–1). They turn the flag on; the old calls start returning the compatibility
objects, and they compare their pages.

**Why this priority**: useful for early checks on a copy of a customer's site, but Phase 2 (User
Story 2) is where the proof happens by default.

**Independent Test**: on an instance in Phase 1, render a fixture page with the flag unset and with
it on; the outputs are identical, and with the flag on the call is served by the compatibility
objects.

**Acceptance Scenarios**:

1. **Given** an instance in Phase 0 or 1 with the flag unset (the default there), **When** a template
   calls `$estool.esSearch` / `$estool.esRaw`, **Then** behavior is exactly today's.
2. **Given** an instance in Phase 0 or 1 with the flag on, **When** a template calls them, **Then**
   they return the compatibility objects.

---

### User Story 3 - Find out which templates read something the wrapper does not serve (Priority: P3)

A template reads a member the wrapper cannot serve (for example `$r.hits.sortFields`, which the
OpenSearch client does not return). The page still renders, without that value. An operator reading the
logs sees a warning that names the member, so the template can be found and fixed.

**Why this priority**: the gap is small and rare, but without a signal it fails silently: the page
renders with a value missing and nobody knows why.

**Independent Test**: render a template that reads an uncovered member through the wrapper; the
page renders, and the log contains one warning naming that member. Rendering it many times in a
row does not produce one warning per render.

**Acceptance Scenarios**:

1. **Given** a template that reads a member the wrapper does not serve, **When** the page renders,
   **Then** the render completes and that expression renders as Velocity renders any unresolved
   reference: the reference text itself, or nothing when written with `$!`.
2. **Given** the same template rendered repeatedly, **When** the log is read, **Then** the warning
   names the member, and it is rate-limited instead of logged once per render.

---

### Edge Cases

- **A content type with a field named `map`**: on a content map, `$item.map` returns that field's
  value, as before; only types without such a field get the contentlet's map (FR-020).
- **A template that prints the whole response** (`$r`, `$r.toString()`): it prints JSON shaped like
  Elasticsearch's (`took`, `timed_out`, `_shards`, `hits`, `aggregations`, `suggest`); values the
  engines compute differently (scores, shard layout, index names) differ, as anywhere else.
- **`sourceAsMap` holds only `identifier` and `inode`**: the raw search asks the index for those two
  fields alone, on both engines and since before this change, so `$hit.sourceAsMap.title` never
  resolved. Field values come from the contentlets (`esSearch`, `search`).
- **An aggregation whose shape is not captured** (range, filters, geo and pipeline aggregations):
  not covered; the expression renders as an unresolved reference and the warning names it.
- **Values that exist only when the query asks for them** (`explanation` needs `explain`, `version`
  needs `version`, `innerHits` needs a nested or collapse query): when the query did not ask, they
  render as they did on Elasticsearch for the same query (empty or the engine's "not set" value).
- **`maxScore` with no scored hits**: Elasticsearch printed `NaN`; OpenSearch returns nothing. The
  neutral response keeps it absent; the wrapper prints `NaN` in that case, as before.
- **Relevance scores differ between engines**: `score` and `maxScore` are computed by each engine
  (and depend on how documents are spread across shards), so the same query on the same data can
  give slightly different numbers on Elasticsearch and OpenSearch. The wrapper serves the value
  OpenSearch computed; it does not try to reproduce Elasticsearch's number.
- **Code that depends on the real type** (`$r.class`, passing a hit to a Java method or view tool
  that expects the Elasticsearch class): cannot be covered by design.
- **A query the neutral search rejects** (syntax OpenSearch does not accept): the old call fails
  the same way the new `$estool.search` / `raw` fail on that query today; the wrapper does not hide
  query errors.
- **Query normalization**: the old calls and the neutral calls must treat the query text the same
  way (the neutral calls lowercase it), so the same query matches the same documents. If the old
  call did not normalize in the same way, the difference is documented and tested, not left implicit.
- **Permissions and live/working mode**: the wrapper path runs with the same user, live/working
  mode and front-end role handling as the old call, so a visitor never sees content the old call
  would have hidden.
- **Results with no hits**: totals print `0 hits`, iteration produces nothing, aggregations are
  empty; nothing renders `null` or a stack trace.
- **A content item that exists in the index but can no longer be loaded** (deleted between search
  and load): handled the same way the neutral `$estool.search` handles it today.

## Requirements *(mandatory)*

### Functional Requirements

**Behavior by phase**

- **FR-001**: In Phase 3, `$estool.esSearch(query)` and `$estool.esRaw(query)` MUST return
  compatibility objects built from the neutral search, instead of failing the render or returning
  `null`.
- **FR-002**: In Phases 0–1 with the flag unset or off, and in Phase 2 with the flag explicitly off,
  both calls MUST behave exactly as today, returning
  the real Elasticsearch types.
- **FR-003**: A feature flag MUST control the wrapper before Phase 3, with a default that depends on
  the phase: **off** in Phases 0–1 (turning it on returns the compatibility objects), **on** in
  Phase 2 (turning it off returns to today's behavior, as an escape hatch while a template is
  fixed). In Phase 3 the flag MUST have no effect: the compatibility objects are always returned.
  Both defaults are stated where the flag is declared. The
  flag follows the repository's feature-flag convention (declared in the flag registry, `FEATURE_FLAG_`
  prefix, default stated where it is declared).
- **FR-004**: The wrapper path MUST use the same user, live/working mode and front-end-role handling
  as the old call, and MUST apply the same query handling as the neutral `$estool.search` /
  `$estool.raw`.

**What the wrapper serves (covered members)**

- **FR-005**: The result of `esSearch` MUST behave as a list of **contentlets**, as it does today:
  iteration, `size`, `get(n)`, `isEmpty`, `contains`, `subList`, `getFirst`/`getLast` and the other
  read-only list methods, so `$item.map.fieldName` and every other contentlet member keep resolving.
- **FR-006**: The result of `esSearch` MUST serve `totalResults`, `count`, `hits`, `aggregations`,
  `suggestions`, `response`, `contentlets`, `query`, `rewrittenQuery`, `queryTook`, `populationTook`
  and `scrollId` under those names.
- **FR-007**: The response (`esSearch(...).response` and the result of `esRaw`) MUST serve `hits`,
  `took`, `aggregations`, `suggest`, `scrollId`, `timedOut`, `terminatedEarly`, `totalShards`,
  `successfulShards`, `skippedShards`, `failedShards` and `shardFailures`.
- **FR-008**: `hits` MUST serve `totalHits`, `maxScore`, `hits` (the list), `getAt(n)` and
  iteration. `totalHits` MUST print as it does today (for example `12 hits`) and serve its value.
  `maxScore` MUST print `NaN` when there is no score, as Elasticsearch did. The `NaN` is produced by
  the wrapper when it renders an absent value; the neutral response keeps it absent (FR-012), so the
  raw search JSON does not change (FR-013).
- **FR-009**: Each hit MUST serve `id`, `index`, `score`, `sourceAsMap`, `sourceAsString` (the
  source as JSON), `sortValues`, `fields`, `highlightFields` (fragments as text), `version`,
  `seqNo`, `primaryTerm`, `explanation`, `innerHits` (each served as hits, with these same members)
  and `matchedQueries`.
- **FR-010**: `took` MUST print the way Elasticsearch's time value prints (`12ms`, `1.5s`) and serve
  its usual readers (`millis`, `seconds`, `minutes`, and the `get…` forms).
- **FR-011**: Aggregations MUST serve, reusing the neutral aggregation types that already keep
  `$results.aggregations` compatible (#36026): for terms and histogram aggregations, `buckets` and,
  per bucket, `key`, `keyAsString`, `keyAsNumber`, `docCount` and nested aggregations; for top-hits
  aggregations, `hits` with the members of FR-008 and FR-009; for metric aggregations (avg, sum,
  min, max, cardinality, value count), `value` and `valueAsString`. Where the engines differ, the
  wrapper prints what Elasticsearch printed:
  - `valueAsString` is computed from the value when the engine does not send it (OpenSearch sends
    it only when the query sets a format; Elasticsearch always computed it);
  - an aggregation with no `meta` in the query has no metadata (`null`), not an empty map, so
    `$!agg.metadata` prints nothing and `#if($agg.metadata)` is false;
  - a numeric histogram key keeps its decimal form (`1.0`, `0.5`), as Elasticsearch prints it, so
    the buckets of a fractional interval stay distinct; date histogram keys stay epoch-millis.
  The order in which aggregations are iterated may differ between engines (each server writes them
  in its own order); access by name is unaffected.
- **FR-011a**: Suggestions MUST be served with the old navigation: by suggestion name, then its
  entries (`text`, `offset`, `length`), then each entry's options (`text`, `score`, `highlighted`,
  `freq` where the engine returns it).

**Capturing the values the neutral response does not keep yet (closes #38766)**

- **FR-012**: The neutral search response MUST capture, from both engines, every value FR-007 to
  FR-011a needs that it does not keep today: `timedOut`, `terminatedEarly`, shard counts and shard
  failures; `maxScore` on the hit list; per hit `version`, `seqNo`, `primaryTerm`, `explanation`,
  `innerHits` and `matchedQueries`; metric aggregation values. A value the engine did not return
  (because the query did not ask for it) is captured as absent, not as a default that prints
  differently. Defaults Elasticsearch printed for an absent value (such as `NaN` for `maxScore`)
  belong to the wrapper, never to the captured value.
- **FR-013**: The capture MUST stay invisible outside Velocity:
  - every new member is readable from Velocity by its plain name (JavaBean getters, including on new
    nested types);
  - the JSON returned by the raw search REST endpoint is byte-identical before and after this
    change; the Elasticsearch-named members are hidden from JSON serialization, which also keeps
    them out of `$json.generate`;
  - Java signatures of the neutral types and of the tool MAY change where serving a template
    requires it (amended 2026-12-10): `getAggregations()` returns `AggregationMap` and
    `getSuggest()` / `getSuggestions()` return `SuggestMap` (both still `Map`s), and `esSearch` /
    `esRaw` return `Object`. Plugins compiled against the previous signatures must be recompiled or
    migrated; migrating plugins is an expected part of the OpenSearch migration (#37466).
- **FR-013a**: The member list of FR-005 to FR-011a is the **coverage contract**. The read-only audit
  (#37520), when it resumes, classifies against this list.

**What happens with members the wrapper does not serve**

- **FR-014**: Reading a member the wrapper does not serve MUST NOT fail the render. The expression
  renders as Velocity renders any unresolved reference (the reference text itself, or nothing when
  written with `$!`), and a rate-limited warning names the member read (once per member, template and
  line per interval, not once per render). The warning covers any neutral search result, so it
  also reports `$estool.search` / `raw` templates reading a member that does not exist.
- **FR-015**: The warning MUST NOT include query text, query-string parameters, field values, or
  user data: only the member, the result type, the template and line that read it, and the page
  path.

**Independence from Elasticsearch**

- **FR-016**: No member a template reads from the wrapper may be declared with an Elasticsearch
  type, and the neutral types MUST NOT extend or implement one. Two Elasticsearch dependencies
  remain, and both go away with the client: the factories that build the neutral types from an
  Elasticsearch response, and the hit `fields` built from an Elasticsearch response, which keep
  Elasticsearch's own field objects (so they print as before). In Phase 3 every value is neutral.

**Retiring the Phase 3 failure path**

- **FR-017**: The Phase 3 failure of `$estool.esSearch` / `esRaw`, and the opt-in flag that makes
  them return `null` there, MUST be removed or made unreachable for the Velocity tool. Configuring
  the old flag on an upgraded instance MUST NOT break startup or rendering.
- **FR-018**: The deprecation notes on `esSearch` / `esRaw` MUST stop describing Phase 3
  failure and MUST NOT tie removal to the end of the migration. They MUST say that existing
  templates keep working in every phase, Phase 3 included, that the calls will be removed in a
  later, announced release, and that `$estool.search` / `$estool.raw` are the calls for new code.
  The calls stay `@Deprecated(forRemoval = true)`.

**Documentation**

- **FR-019**: The search API migration guide and the OpenSearch migration runbook MUST state that
  existing templates keep working in Phase 3, list what the wrapper does not cover, and point at
  the read-only audit (#37520) for finding those uses.

**Moving to the neutral calls**

- **FR-020** *(amended 2026-12-10)*: A template moved from `$estool.esSearch` to `$estool.search`
  MUST keep reading `$item.map.<field>`. The old call hands out contentlets, where `$item.map` is the
  contentlet's map; the new call hands out content maps, where `$item.map` looked up a field named
  `map` and printed nothing. On a content map, `$item.map` MUST return the contentlet's map unless
  the content type has a field named `map`, which still wins. This also applies to the content maps
  `$dotcontent` returns.

### Not covered (by design)

- Elasticsearch internals no template uses: `writeTo`, `toXContent`, `remoteAddress`, `docId`,
  `getInternalResponse`, `shard`, `nestedIdentity`, `clusterAlias`, `sourceRef`.
- Response diagnostics: `status`, `clusters`, profile results, `pointInTimeId`.
- `sortFields`, `collapseField`, `collapseValues`: the OpenSearch client (3.3.0) does not return
  them on the hit list, so there is nothing to capture in Phase 3.
- Aggregations whose shape is not captured: range, filters, geo and pipeline aggregations.
- Anything that depends on the real Elasticsearch type (`$r.class`, `instanceof`, Java methods that
  take the Elasticsearch class).
- Java callers (plugins, OSGi bundles) of the Java API behind the tool: they depend on the types at
  compile time, which no wrapper can fix. They stay as they are; the plugin audit is #37466.

### Key Entities

- **Compatibility result**: what `esSearch` returns through the wrapper: the neutral
  `ContentSearchResults`, a list of contentlets plus the result-level members (totals, hits,
  aggregations, timings, query).
- **Compatibility response**: what `esRaw` returns through the wrapper, and what
  `esSearch(...).response` returns: the neutral `ContentSearchResponse`. Hits, timing, aggregations.
- **Compatibility hits / hit**: the hit list and each hit, with the members listed in FR-008 and
  FR-009.
- **Time value**: `took`, printed and read as Elasticsearch's time value.
- **Captured values**: what the neutral response gains (FR-012): run status and shard counts,
  `maxScore`, per-hit metadata, metric aggregation values, each either present or absent.
- **Coverage contract**: the member list of FR-005 to FR-011a, each marked covered or not covered.
  Shared with #37520 (what to report).

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A fixture template exercising every covered member renders byte-identical output on
  Elasticsearch (Phase 0) and through the wrapper (Phase 3) for every member that does not depend on
  the engine's scoring (ids, totals, field values, aggregation buckets and values, the format of
  `took`). For `score` and `maxScore`, the same documents appear in the same relative order and the
  values print in the same format.
- **SC-002**: In Phase 3, zero renders fail and zero calls return `null` because of
  `$estool.esSearch` / `esRaw`.
- **SC-003**: With the flag off, Phases 0–2 render exactly as before this change (the existing tests
  of the tool keep passing unchanged).
- **SC-004**: Rendering a template that reads an uncovered member 1,000 times in a row produces at
  most one warning for that member per rate-limit interval, and every render completes.
- **SC-005**: No member a template reads from the wrapper is declared with an Elasticsearch type,
  and in Phase 3 no value it returns is an Elasticsearch object (verifiable by inspecting the
  declared types and a Phase 3 render).
- **SC-006**: The raw search REST endpoint returns byte-identical JSON for the same query before
  and after this change, on both engines. Exception, added by #38980: a fractional numeric
  histogram key keeps its decimals (`"50.5"`) instead of being truncated, so buckets of a
  fractional interval no longer share a key; whole-number keys are unchanged.
- **SC-007**: A page that uses the old calls renders in Phase 3 in comparable time to the same page
  using `$estool.search` / `raw` (no more than 10% slower on the fixture).
- **SC-008**: For a front-end user with limited permissions, in live mode, the wrapper returns
  exactly the same set of contents the old call returned on Elasticsearch for that user.

## Legacy Considerations *(dotCMS-specific — mandatory)*

- **Existing behavior touched**: the Velocity search tool (`$estool`) and its two deprecated calls,
  part of the long-lived template surface that customers have written against for years. The
  neutral calls (`search`, `raw`) keep their behavior; the neutral response types they return gain
  members (FR-012), additively.
- **Backward-compatibility expectations**: existing templates MUST keep working unchanged; that is
  the purpose. Phases 0–1 are unchanged by default. Phase 2 changes by default: the old calls read
  OpenSearch through the wrapper instead of Elasticsearch directly, and the flag restores today's
  behavior. The opt-in "return null in Phase 3" flag
  becomes obsolete; leaving it configured must be harmless. No schema change, no index mapping
  change, no REST or GraphQL contract change (FR-013 keeps the raw search JSON identical). Plugins
  built against the neutral types or calling `esSearch` / `esRaw` from Java may need to be
  recompiled or migrated (FR-013), as expected for the migration. The deprecation stays (new code should use `search` /
  `raw`); removal is no longer tied to Phase 3 and comes in a later, announced release.
  `$item.map` on a content map (`$estool.search`, `$dotcontent`) used to print nothing when the type
  has no field named `map`; it now returns the contentlet's map (FR-020).
  On the neutral path the old calls run the `search` / `searchRaw` plugin hooks, not the deprecated
  `esSearch` / `esSearchRaw` ones (amended 2026-12-10); a plugin that watches template searches must
  implement the new hooks, as the search API migration guide already asks.
- **Known related decisions**: #36026 chose full backward compatibility for `$results.aggregations`
  over a documented breaking change; this feature extends the same decision to the rest of the
  result. #37520 is narrowed to a read-only audit that reports the uses this wrapper does not cover.
  #38766 (capture the missing values) is delivered here, in the same PR (FR-012). The plan will consult `dotCMS/platform-adrs`.

## Assumptions

- The neutral search (`SearchAPI.search` / `searchRaw`) already returns, on both engines, the hits,
  totals, timing, sort values, fields, highlight fragments and aggregation tree this spec calls
  covered; this was checked against the neutral response types on `main` on 2026-12-08.
- Velocity resolves members by name through getters, `is…` methods, map keys and plain methods, so
  same-named members are enough; no template syntax changes.
- The rate-limited warning uses the logging facility the tool already uses for the Phase 3 warning.
- The OpenSearch client in use (3.3.0) returns `timedOut`, `terminatedEarly`, shard statistics,
  `maxScore`, and per hit `version`, `seqNo`, `primaryTerm`, `explanation`, `innerHits` and
  `matchedQueries`; it does not return `sortFields` or collapse values (checked against the client
  jar on 2026-12-08). Histogram aggregations already fill buckets on both engines; range does not.
- The read-only audit (#37520) is parked; this feature does not depend on it. When it resumes, its
  classification follows the coverage contract defined here.
