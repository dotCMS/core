# Search API Migration Guide

This guide is for two audiences:

- **Plugin and integration developers** who call `ContentletAPI` or `ESSeachAPI` from Java —
  sections 1, 2, 4 and 5, and [section 7](#7-plugin-migration-lifecycle) for when to migrate.
- **Template authors** who use the `$estool` Velocity tool — section 3, which is self-contained
  and written entirely in Velocity rather than Java.

The changes described here are part of the ongoing ES → OpenSearch migration. The
deprecated Java methods listed below **will be removed** when dotCMS completes the cutover
to OpenSearch. Migrate before that happens: Java code will fail to compile. Java calls to
`esSearch` / `esSearchRaw` already fail at runtime in Phase 3, and hooks on them stop running
for template searches from Phase 2 (see [section 7](#7-plugin-migration-lifecycle)). Templates that
call the deprecated `$estool.esSearch` / `$estool.esRaw` keep working in every phase,
including Phase 3 (see [section 3](#estool-essearch-esraw)); new templates should still use
`$estool.search` / `$estool.raw`. Those two Velocity calls are also marked
`@Deprecated(forRemoval = true)`, but they are not being removed from the Velocity layer for
now, so that existing templates keep working; the Elasticsearch-specific Java APIs behind them
are what gets removed.

---

## 1. `ContentletAPI` — deprecated search methods

### What was deprecated

| Method | Return type | Status |
|--------|-------------|--------|
| `esSearch(String esQuery, boolean live, User user, boolean respectFrontendRoles)` | `ESSearchResults` | `@Deprecated(forRemoval = true)` |
| `esSearchRaw(String esQuery, boolean live, User user, boolean respectFrontendRoles)` | `SearchResponse` | `@Deprecated(forRemoval = true)` |

Both methods delegate to `ESSeachAPI` directly and return Elasticsearch-specific types
(`ESSearchResults`, `org.elasticsearch.action.search.SearchResponse`). They will be
removed at OS cutover.

### Replacements

| Old method | New method | New return type |
|------------|------------|-----------------|
| `esSearch(...)` | `search(String query, boolean live, User user, boolean respectFrontendRoles)` | `ContentSearchResults<Contentlet>` |
| `esSearchRaw(...)` | `searchRaw(String query, boolean live, User user, boolean respectFrontendRoles)` | `ContentSearchResponse` |

The new methods route through the phase-aware `SearchAPI` router (ES in phases 0–1,
OpenSearch in phases 2–3) and return vendor-neutral DTOs.

### Migration example

```java
// Before
ContentletAPI contentletAPI = APILocator.getContentletAPI();

ESSearchResults results = contentletAPI.esSearch(query, false, user, false);
for (Object obj : results) {
    Contentlet c = (Contentlet) obj;
    // ...
}

SearchResponse raw = contentletAPI.esSearchRaw(query, false, user, false);
SearchHit[] hits = raw.getHits().getHits();

// After
ContentSearchResults<Contentlet> results = contentletAPI.search(query, false, user, false);
for (Contentlet c : results) {
    // no cast needed
}

ContentSearchResponse raw = contentletAPI.searchRaw(query, false, user, false);
List<SearchHit> hits = raw.hits().getHits(); // neutral SearchHit DTO
```

Note the accessor names on `SearchHits`: its record components are declared `getHits` and
`getTotalHits` (so that Velocity can resolve them as bean properties), which means the Java
calls are `hits().getHits()` and `hits().getTotalHits()` — not `hits().hits()`.

---

## 2. `ContentletAPIPreHook` / `ContentletAPIPostHook` — deprecated hook methods

If your OSGi plugin implements either hook interface to intercept search calls, the
following methods are deprecated and will be removed:

### `ContentletAPIPreHook`

| Deprecated | Replacement |
|-----------|-------------|
| `boolean esSearch(String esQuery, boolean live, User user, boolean respectFrontendRoles)` | `boolean search(String query, boolean live, User user, boolean respectFrontendRoles)` |
| `boolean esSearchRaw(String esQuery, boolean live, User user, boolean respectFrontendRoles)` | `boolean searchRaw(String query, boolean live, User user, boolean respectFrontendRoles)` |

### `ContentletAPIPostHook`

| Deprecated | Replacement |
|-----------|-------------|
| `void esSearch(String esQuery, boolean live, User user, boolean respectFrontendRoles)` | `void search(String query, boolean live, User user, boolean respectFrontendRoles)` |
| `void esSearchRaw(String esQuery, boolean live, User user, boolean respectFrontendRoles)` | `void searchRaw(String query, boolean live, User user, boolean respectFrontendRoles)` |

Both replacement methods have default no-op implementations in the interface, so you
only need to override them if you need to intercept those calls.

`ContentletAPIInterceptor.esSearch` used to notify `ContentletAPIPostHook.esSearchRaw` by mistake; it
now notifies `ContentletAPIPostHook.esSearch`. A plugin that observed `esSearch` through
`esSearchRaw` must implement `esSearch` (or `search`) instead.

**Velocity's `$estool.esSearch` / `esRaw` from Phase 2 on.** When these calls take the neutral path
(Phase 2 by default, Phase 3 always, or with `FEATURE_FLAG_OPEN_SEARCH_LEGACY_ES_SEARCH_COMPAT=true`)
they go through `ContentletAPI.search` / `searchRaw`, so the `search` / `searchRaw` hooks run and the
deprecated `esSearch` / `esSearchRaw` hooks do not. A plugin that audits or vetoes template searches
must implement `search` and `searchRaw`.

### Migration example

```java
// Before
public class MyPreHook implements ContentletAPIPreHook {
    @Override
    public boolean esSearch(String esQuery, boolean live, User user, boolean respectFrontendRoles) {
        Logger.info(this, "intercepted esSearch: " + esQuery);
        return true;
    }
}

// After — until Phase 3, keep the esSearch override next to the new one:
// in Phases 0–1 template searches still fire esSearch, from Phase 2 they fire search.
public class MyPreHook implements ContentletAPIPreHook {
    @Override
    public boolean search(String query, boolean live, User user, boolean respectFrontendRoles) {
        Logger.info(this, "intercepted search: " + query);
        return true;
    }

    @Override
    public boolean esSearch(String esQuery, boolean live, User user, boolean respectFrontendRoles) {
        return search(esQuery, live, user, respectFrontendRoles);
    }
}
```

A search fires one of the two hooks, never both, so delegating one to the other does not
count anything twice. Do the same for `searchRaw` / `esSearchRaw`, and remove the deprecated
overrides once the installation is in Phase 3.

---

## 3. Velocity / VTL — `$estool` viewtool

The viewtool backed by `ESContentTool` is registered under the key **`estool`**
(`toolbox.xml`), so templates reach it as `$estool`. Two of its methods changed return
types in this release.

> **Velocity is not Java.** Velocity resolves `$a.b` through JavaBean getters, so the
> Java call `response.hits().getHits()` is written `$response.hits.hits` in a template —
> no parentheses, and the getter name is what has to exist. The record accessors used in
> the Java examples earlier in this guide (`hits()`, `tookMillis()`) are **not** reachable
> from VTL; the bean aliases are. Every VTL snippet below is written the way it must
> appear in a template.

<a id="estool-writing-a-new-template"></a>

### Writing a new template

`$estool` has two calls. Pick by what the template shows:

| You need | Call | What comes back |
|----------|------|-----------------|
| Content to render: titles, URLs, images, any field | `$estool.search($query)` | A list of content maps (the same objects `$dotcontent` returns), plus the index response in `.response` |
| Only counts, aggregations or identifiers | `$estool.raw($query)` | The index response alone; no content is loaded from the database |

A list of content with `search`:

```velocity
#set($query = '{
  "query": { "query_string": { "query": "+contentType:Blog +live:true" } },
  "sort":  [ { "blog.postingDate": "desc" } ],
  "size": 10, "from": 0
}')
#set($results = $estool.search($query))
Showing $results.size() of $results.response.hits.totalHits.value
#foreach($post in $results)
  <a href="$post.urlMap">$post.title</a> ($post.postingDate)
#end
```

Each item is a content map: `$post.title`, `$post.urlMap`, an image field's `$post.image.shortyUrl`,
and so on. `size` and `from` page the results; `totalHits` is the number that matched.

Aggregations, with a nested one, using `raw`:

```velocity
#set($query = '{
  "query": { "query_string": { "query": "+live:true" } },
  "size": 0,
  "aggs": {
    "by_type": {
      "terms": { "field": "contenttype_dotraw", "size": 10 },
      "aggs": { "by_month": { "date_histogram": { "field": "moddate", "calendar_interval": "month", "format": "yyyy-MM", "min_doc_count": 1 } } }
    }
  }
}')
#set($r = $estool.raw($query))
#foreach($type in $r.aggregations.by_type.buckets)
  $type.key: $type.docCount
  #foreach($month in $type.aggregations.by_month.buckets)
    $month.keyAsString: $month.docCount
  #end
#end
```

Things that surprise people:

- **A `raw` hit carries no fields.** `$hit.sourceAsMap` holds only `identifier` and `inode`. To show
  a field, use `search`, or load the content: `$dotcontent.find($hit.sourceAsMap.identifier).title`.
- **The query is lowercased before it runs.** Name aggregations in lower case (`by_type`, not
  `byType`): an aggregation declared `byType` comes back as `bytype`, and `$r.aggregations.byType`
  is empty. Field names and values are lowercased too. The one exception is a date or number
  `format` (in an aggregation, `docvalue_fields` or a `range` query), which keeps its case, so
  `"yyyy-MM"` still means year and month.
- **Date buckets.** On a `date_histogram` bucket, `$bucket.keyAsString` is the date as the query's
  `format` printed it (`2024-01`), or in the index's default date format when the query sets none.
  `$bucket.key` and `$bucket.keyAsNumber` are the same date in epoch milliseconds, for when the
  template formats it itself: `$date.format('MMMM yyyy', $date.toDate($bucket.keyAsNumber))`.
  The same holds for date buckets in Site Search aggregations. A template that read the
  milliseconds from `keyAsString` should read `keyAsNumber` instead.
- **Terms on a date or number field.** On a `terms` bucket over a date field (`modDate`), `search`
  and `raw` give the date as the search engine formatted it in both `$bucket.key` and
  `$bucket.keyAsString`, and `$bucket.keyAsNumber` prints nothing. `esSearch` and `esRaw` give
  `$bucket.key` and `keyAsNumber` in epoch milliseconds, as Elasticsearch's own bucket did, in every
  phase. On a number field (`languageId`), every call gives the number.
- **A missing name renders nothing.** A `#foreach` over a name that does not exist produces no
  output and no error. When a loop renders empty, check the spelling and the case first.

<a id="estool-moving-from-essearch"></a>

### Moving from `esSearch` to `search`

A template that calls `$estool.esSearch` / `$estool.esRaw` keeps working in every phase, including
Phase 3, so there is no need to migrate it immediately (see
[how the deprecated calls keep working](#estool-essearch-esraw)). They are deprecated, though:
write new templates with `search` and `raw`, and move existing ones when convenient.

The replacements are `search` and `raw`, in that pairing. Most templates move by changing the call name alone; these read the same with
both calls:

- the response, directly or through `$json.generate`, including `.aggregations.get("asMap").<name>`
  at any level, `totalHits`, `$hit.sourceAsMap` and every bucket's `key`, `keyAsString` and
  `docCount`, `date_histogram` buckets included. The exception is the `key` of a `terms` bucket over
  a date field: `esSearch` gives epoch milliseconds and `search` the formatted date (see
  [Terms on a date or number field](#estool-writing-a-new-template));
- on each item, `$c.getStringProperty("x")` and the other typed getters (`getLongProperty`,
  `getBoolProperty`, `getDateProperty`, `getFloatProperty`), `$c.getIdentifier()`, `$c.getInode()`,
  `$c.getLanguageId()` and `$c.getModDate()`;
- an image or file field printed as text, as in `/dA/$c.image`: the stored identifier.

What still differs is the item itself. `esSearch` returns the stored content, while `search` returns
content maps, the objects `$dotcontent` returns, which resolve some fields into objects:

| Template reads, on an item | With `esSearch` | With `search` | Change it to |
|----------------------------|-----------------|---------------|--------------|
| A select, radio, multi-select or checkbox field (`$c.color`) | The stored value, so `#if($c.color == "blue")` matches | A helper object, so `==` against a string does not match | `$c.color.selectValue` (select, radio) or `$c.colors.selectedValues` (multi-select, checkbox), or `$c.contentObject.getStringProperty("color")` for the stored value |
| A binary field printed as text (`$c.file`) | The stored value | A description of the file | Read what the template needs from it, for example `$c.file.rawUri` or `$c.file.name` |
| A relationship or category field | Not resolved | The related content (content maps) or the categories, as objects | Loop over the objects |

`$c.contentObject` is the stored content behind a content map, for any value a template needs
exactly as `esSearch` returned it.

The subsections below are the reference for what changed in each call.

### `$estool.search(query)`

| | Before | After |
|--|--------|-------|
| Return type | `ESSearchResults` (extends raw `List`) | `ContentSearchResults<ContentMap>` (implements `List<ContentMap>`) |
| Element type | `ContentMap` | `ContentMap` (unchanged) |

**Impact:** Templates that iterate over the result with `#foreach` are unaffected —
the elements are still `ContentMap` objects with the same properties.

```velocity
## This continues to work unchanged
#foreach($content in $estool.search($query))
  $content.title
#end
```

Templates that access the result as `ESSearchResults` through a Java helper or cast
will fail at runtime. Replace with `ContentSearchResults`.

**`$item.map.<field>` on content maps.** A template moved from `$estool.esSearch` to
`$estool.search` often keeps `$item.map.title`, written for the contentlets the old call returns.
On a `ContentMap` (what `$estool.search` and `$dotcontent` return) `$item.map` now returns the
contentlet's map, so that line keeps working. A content type with a field named `map` still gets
that field's value.

<a id="estool-essearch-esraw"></a>

### `$estool.esSearch(query)` / `$estool.esRaw(query)` — keep working in every phase

Both calls are deprecated, but they keep working and existing templates do not have to be
rewritten right away. They are marked `@Deprecated(forRemoval = true)`, yet they are not being
removed from the Velocity layer for now: only the Elasticsearch-specific Java APIs are. In Phase 3, and by default in Phase 2, they return the same neutral types as
`$estool.search` / `$estool.raw` (`ContentSearchResults` of `Contentlet` for `esSearch`,
`ContentSearchResponse` for `esRaw`), and those types answer to the Elasticsearch member names:
`$r.hits.totalHits`, `$r.took`, `$hit.sourceAsMap`, `$agg.buckets`, `$bucket.keyAsString`,
`$r.suggest`, and the rest. A template keeps rendering the same text with no change.

| Phase | What `esSearch` / `esRaw` return | Feature flag `FEATURE_FLAG_OPEN_SEARCH_LEGACY_ES_SEARCH_COMPAT` |
|-------|----------------------------------|------------------------------------------------------------------|
| 0–1 | Elasticsearch's own types, as before | Unset or `false` by default. `true` serves them through the neutral search instead, to try it early |
| 2 | The neutral types, reading OpenSearch (with the usual fallback to Elasticsearch on error) | Unset or `true` by default. `false` returns to Elasticsearch's own types while a template is fixed |
| 3 | The neutral types | Ignored |

The old flag `FEATURE_FLAG_OPEN_SEARCH_LEGACY_ES_SEARCH_RETURNS_NULL` no longer does anything;
leaving it configured is harmless.

What does **not** carry over, because it cannot:

- Anything that depends on the real Elasticsearch class: `$r.class`, passing a hit to a Java helper
  that expects the Elasticsearch type, Elasticsearch internals (`writeTo`, `toXContent`, `shard`…).
- Aggregation types whose shape the neutral search does not capture: range, filters, geo and
  pipeline aggregations.
- `sortFields` and collapse values, which OpenSearch does not return.
- Values each engine computes on its own: relevance scores (`score`, `maxScore`, a `_score` sort
  value), shard layout, physical index names, and the order in which aggregations are iterated
  (access by name is unaffected).
- Hit `fields` and `explanation` only exist when the query asks for them
  (`docvalue_fields`, `explain`), as on Elasticsearch.
- `$hit.sourceAsMap` holds only `identifier` and `inode`, on both engines and as before: the raw
  search asks the index for those two fields alone. Field values come from the contentlets.

Where the engines differ, the neutral types print what Elasticsearch printed: a metric's
`valueAsString` is computed when OpenSearch does not send one, an aggregation with no `meta` has
no metadata (`$!agg.metadata` prints nothing), and a numeric histogram key keeps its decimal form
(`1.0`).

**`$json.generate(...)` of the aggregations.** Elasticsearch's aggregations are not a map, so
`$json.generate` printed them as `{"asMap": {<name>: ...}, "fragment": true}`, and templates written
for it read `$results.aggregations.get("asMap").<name>.buckets` (bucket sub-aggregations the same
way, `$bucket.aggregations.get("asMap")`). What `esSearch` / `esRaw` return prints that same shape
(#39024), whether the template generates the whole response, `$r.aggregations` or a single bucket:
each aggregation prints `name`, `type`, `metadata`, its buckets (or a metric's `value` /
`valueAsString`) and `fragment`; each bucket prints `key`, `keyAsString`, `docCount`,
`aggregations` and `fragment`. Known differences: terms aggregations do not print
`docCountError` / `sumOfOtherDocCounts`, which are not captured; a date bucket prints its key as
epoch-milliseconds, as `$bucket.key` does; and a `top_hits` aggregation prints its hits in the
neutral hit shape. Note that on the generated JSON `.asMap` is the JSON
object's own `getAsMap()`, not the `asMap` key — use `.get("asMap")`, as on Elasticsearch. Reading
the aggregations directly, without `$json.generate` (`$r.aggregations.by_folder.buckets`,
`.asMap`, `.get(...)`, `entrySet()`, `asList()`), works as before. `$estool.search` /
`$estool.raw` are not affected: `$json.generate` keeps keying their aggregations by name (#36435).

Two consequences reach every caller of the neutral types, not only these templates. On OpenSearch,
metric aggregations (avg, sum, min, max, cardinality, value_count) now appear in the aggregation
tree, as they always did on Elasticsearch; before, the OpenSearch conversion dropped them, so a
site-search or `$estool.search` template that loops over every aggregation sees them again from
Phase 2 on (`/api/es/raw` still leaves them out, so its JSON does not change). And
`Aggregation.getMetadata()` is `null`, not an empty map, when the query declared no `meta`: Java code
that calls a method on it must check for `null` first.

**Finding the gaps.** Reading a member that does not exist does not break the page: the expression
renders as Velocity renders any unknown reference, and a rate-limited warning names the member,
the result type, the template and line, and the page path (never the query or its values). Every
warning starts with `[VTL-COMPAT]`, so `grep '\[VTL-COMPAT\]' dotcms.log` lists the affected templates
and pages. The log is not a complete list: Velocity calls
the warning only for a plain reference (`$r.member`), not for a quiet one (`$!r.member`) nor for one
tested in `#if($r.member)`, because `event_handler.invalid_references.quiet` and `.tested` are off by
default. To find every call across an instance, search stored templates, containers and `.vtl`
files for `esSearch` / `esRaw`; the log lists only the ones a page has rendered.

**From Java.** `ESContentTool.esSearch` / `esRaw` now return `Object`: Java code that called them
directly must cast, or better, call `search` / `raw`. The `ContentletAPI` methods
`esSearch` / `esSearchRaw` (sections 1 and 4) are unchanged and still read Elasticsearch in every
phase.

### `$estool.raw(query)`

| | Before | After |
|--|--------|-------|
| Return type | `org.elasticsearch.action.search.SearchResponse` | `ContentSearchResponse` |

**Impact:** `ContentSearchResponse.toString()` prints JSON shaped like Elasticsearch's
response (`took`, `timed_out`, `_shards`, `hits.hits[]._id/._index/._score/._source`,
`aggregations`, `suggest`), so templates that print or forward the whole response keep
receiving JSON. It is not Elasticsearch's byte-for-byte output: values each engine computes on
its own (scores, shard layout, index names) differ. It serializes every hit, so avoid it in log
lines. Prefer the structured accessors, or
`$json.generate(...)` (see [JSON output](#json-output-replacing-tostring) below).

```velocity
## Works, but depends on the whole response's shape
#set($json = $estool.raw($query).toString())

## Prefer the structured accessors
#set($raw = $estool.raw($query))
#foreach($hit in $raw.hits.hits)
  $hit.id
#end
```

Accessors on `ContentSearchResponse`, in both dialects:

| In a template (VTL) | From Java | Description |
|---------------------|-----------|-------------|
| `$raw.hits` | `hits()` | `SearchHits` — iterable collection of `SearchHit` |
| `$raw.hits.hits` | `hits().getHits()` | `List<SearchHit>` |
| `$raw.hits.totalHits.value` | `hits().getTotalHits().value()` | Total number of matching documents |
| `$raw.scrollId` | `scrollId()` | Scroll ID for paginated requests, or `null` |
| `$raw.tookInMillis` | `tookMillis()` | Query execution time in milliseconds |
| `$raw.aggregations` | `getAggregations()` | `Map<String, Aggregation>` — the **full** aggregation tree |
| — | `aggregations()` | `Map<String, List<AggregationBucket>>` — first-level **terms only**; nested aggregations and `top_hits` are dropped |

On each `SearchHit`: `$hit.id`, `$hit.index`, `$hit.score`, `$hit.sourceAsMap`,
`$hit.sortValues`.

> **Use `$raw.aggregations`, not the flattened `aggregations()` view.** The flattened map
> keeps only first-level terms aggregations and silently discards nested ones and
> `top_hits`. From VTL, `$raw.aggregations` resolves to `getAggregations()` and returns the
> whole tree; each value exposes `.buckets`, and each bucket exposes `.key`,
> `.keyAsString`, `.keyAsNumber`, `.docCount` and its own nested `.aggregations`.

> **Aggregation names come back lowercased.** Both `search` and `raw` fold the query to
> lower case before running it, as the deprecated methods do, so an aggregation declared as
> `"tagAgg"` is keyed `tagagg` in the response. Only a date or number `format` keeps its case. Looking it up by the name you wrote returns `null`, and a
> `#foreach` over `null` renders nothing rather than failing.

<a id="json-output-replacing-tostring"></a>

### JSON output — what replaces `.toString()`

`.toString()` prints JSON shaped like Elasticsearch's response (see above). When you control
the consumer, two other options give you a payload that does not depend on that shape.

**If the consumer just needs JSON** — a `<script>` block, a fetch endpoint, anything you
control — use `$json.generate(...)`, the `JSONTool` viewtool registered under the key
`json`:

```velocity
#set($raw = $estool.raw($query))
<script>
  var data = $json.generate($raw);
</script>
```

`JSONTool.generate(Object)` builds the JSON reflectively from the object's bean getters.
This path is deliberately supported: `ContentSearchResponse.getAggregations()` is
intentionally **not** annotated `@JsonIgnore` so the reflection-based JSON builder keeps
seeing it, and templates doing `$json.generate($response).aggregations…` keep working
(issue #36435).

For a smaller payload, generate only what the consumer needs:

```velocity
#set($raw = $estool.raw($query))
#set($out = {"total": $raw.hits.totalHits.value, "items": []})
#foreach($hit in $raw.hits.hits)
  #set($ignore = $out.items.add($hit.sourceAsMap))
#end
<script>var data = $json.generate($out);</script>
```

**If the consumer needs the Elasticsearch envelope** — a JavaScript library that parses ES
responses, anything expecting `hits.hits[]._source` — `.toString()` gives it that shape, as does
`/api/es/raw` server-side. Remember that `_source` holds only `identifier` and `inode`, and that
scores and index names come from the engine that answered.

| What you had | What to use now |
|--------------|-----------------|
| `$estool.raw($q).toString()` consumed as JSON | Keeps working; `$json.generate($estool.raw($q))` gives the neutral shape |
| `$estool.raw($q).toString()` parsed as an ES response | Keeps working for the envelope; scores and index names are the engine's own |
| A JS library that parses ES JSON | Keeps working for the envelope, or build the payload the library needs explicitly, as above |

### REST: `/api/es/raw` and `/api/es/search` — histogram keys

These endpoints write a numeric `histogram` bucket key (`key` and `key_as_string`) without
decimals when it is a whole number (`"50"`), as before. A fractional key now keeps its decimals
(`"50.5"`); it used to be truncated, so with a fractional `interval` two buckets came back with the
same key. Only clients that use a fractional interval see a change.

A `date_histogram` bucket's `key_as_string` is the date as the query's `format` printed it
(`"2024-01"`), or in the index's default date format when the query sets none, as Elasticsearch
wrote it before the neutral search types. For a while it was the date in epoch milliseconds; a
client that read the milliseconds from `key_as_string` should read `key`, which stays in epoch
milliseconds. `terms` keys are unchanged.

---

## 4. Return type change: `ESSearchResults` → `ContentSearchResults<T>`

`ESSearchResults` (package `com.dotcms.content.elasticsearch.business`) is not yet
removed but is no longer returned by the new API methods. If your plugin declares
variables of type `ESSearchResults`, update them to `ContentSearchResults<Contentlet>`.

```java
// Before
ESSearchResults results = contentletAPI.esSearch(query, live, user, roles);

// After
ContentSearchResults<Contentlet> results = contentletAPI.search(query, live, user, roles);
```

The key structural difference:

| | `ESSearchResults` | `ContentSearchResults<T>` |
|--|-------------------|-----------------------------|
| Implements | `List` (raw) | `List<T>` (typed) |
| Element access | Requires `(Contentlet)` cast | Type-safe, no cast needed |
| Response metadata | `getResponse()` → `SearchResponse` (ES) | `getResponse()` → `ContentSearchResponse` (neutral) |
| Total results | `getResponse().getHits().getTotalHits().value` | `getTotalResults()` |
| Scroll ID | `getResponse().getScrollId()` | `getScrollId()` |

---

## 5. Summary of new neutral DTOs

These classes replace the Elasticsearch-specific types in the public API:

| Old type (ES-specific) | New type (neutral) | Package |
|------------------------|--------------------|---------|
| `org.elasticsearch.action.search.SearchResponse` | `ContentSearchResponse` | `com.dotcms.content.index.domain` |
| `com.dotcms.content.elasticsearch.business.ESSearchResults` | `ContentSearchResults<T>` | `com.dotcms.content.index.domain` |
| `org.elasticsearch.search.SearchHits` | `SearchHits` | `com.dotcms.content.index.domain` |
| `org.elasticsearch.search.SearchHit` | `SearchHit` | `com.dotcms.content.index.domain` |
| `org.elasticsearch.search.TotalHits` | `TotalHits` | `com.dotcms.content.index.domain` |

---

## 6. Timeline

| Phase | Action |
|-------|--------|
| Now (this release) | `esSearch` / `esSearchRaw` marked `@Deprecated(forRemoval = true)`. New `search` / `searchRaw` methods available. |
| Phase 2 | By default, `$estool.esSearch` / `esRaw` in templates go through `search` / `searchRaw`: the `esSearch` / `esSearchRaw` hooks no longer run for them. Before Phase 3, `FEATURE_FLAG_OPEN_SEARCH_LEGACY_ES_SEARCH_COMPAT` overrides this: `false` keeps the old path in Phase 2, `true` switches already in Phase 1. |
| Phase 3 | Java calls to `esSearch` / `esSearchRaw` throw `DotStateException`: Elasticsearch no longer receives writes. |
| OpenSearch cutover | `esSearch`, `esSearchRaw`, and ES-specific return types removed. Plugins that have not migrated will **fail to compile**. |
| Velocity, every phase | `$estool.esSearch` / `$estool.esRaw` stay deprecated and bridged: they keep working in every phase, including Phase 3, and are not removed at the cutover (section 3). |

Migrate as soon as possible to get the full migration window.

---

## 7. Plugin migration lifecycle

A plugin can depend on the deprecated search in two ways, and each stops working in a
different phase:

| Your plugin… | Phase 2 (reads from OpenSearch) | Phase 3 (OpenSearch only) |
|---|---|---|
| **calls** `ContentletAPI.esSearch` / `esSearchRaw` | Keeps working, but still reads Elasticsearch, so its queries are never checked against OpenSearch | Throws `DotStateException` |
| **hooks** `esSearch` / `esSearchRaw` | By default, the hook stops running for searches made by templates (`$estool.esSearch` / `esRaw`), with no error (see `FEATURE_FLAG_OPEN_SEARCH_LEGACY_ES_SEARCH_COMPAT` in section 6). Java calls to `esSearch` still fire it | The hook still does not run for template searches; Java calls to `esSearch` fail as above |

**Migrate in Phase 0 or 1.** `search` / `searchRaw` work in every phase (they read
Elasticsearch in Phases 0–1), so you can deploy the migrated plugin before the migration
starts and confirm nothing changed.

**Blocker: do not move to Phase 2 until every plugin is migrated.** An unmigrated plugin
blocks the Phase 2 change; it is not a warning to fix later. For hook plugins Phase 2 is the
hard limit, and the failure is silent. For plugins that call `esSearch` the hard limit is
Phase 3, but Phase 2 is where reads are validated against OpenSearch while you can still roll
back to Phase 1; a plugin first exercised against OpenSearch in Phase 3 has no way back.

A plugin is migrated when:

- it no longer calls `esSearch` or `esSearchRaw`;
- its hooks implement `search` and `searchRaw`, keeping the `esSearch` / `esSearchRaw`
  overrides until Phase 3 (see the [hook migration example](#migration-example-1)).
