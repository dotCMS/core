package com.dotcms.content.index.opensearch;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.content.index.ContentFactoryIndexOperations;
import com.dotcms.content.index.IndexContentletScroll;
import com.dotcms.content.index.VersionedIndices;
import com.dotcms.content.index.domain.SearchHits;
import com.dotcms.cost.RequestCost;
import com.dotcms.cost.RequestPrices.Price;
import com.dotcms.exception.ExceptionUtil;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.common.model.ContentletSearch;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotcms.content.index.IndexConfigHelper;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PaginatedArrayList;
import com.dotmarketing.util.UtilMethods;
import com.google.common.annotations.VisibleForTesting;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.liferay.portal.model.User;
import io.vavr.Lazy;
import io.vavr.control.Try;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.FieldSort;
import org.opensearch.client.opensearch._types.mapping.FieldType;
import org.opensearch.client.opensearch._types.OpenSearchException;
import org.opensearch.client.opensearch._types.SortOptions;
import org.opensearch.client.opensearch._types.SortOrder;
import org.opensearch.client.opensearch._types.query_dsl.FunctionScoreQuery;
import org.opensearch.client.opensearch._types.query_dsl.Query;
import org.opensearch.client.opensearch._types.query_dsl.QueryStringQuery;
import org.opensearch.client.opensearch._types.query_dsl.RandomScoreFunction;
import org.opensearch.client.opensearch.core.CountRequest;
import org.opensearch.client.opensearch.core.CountResponse;
import org.opensearch.client.opensearch.core.SearchRequest;
import org.opensearch.client.opensearch.core.SearchResponse;
import org.opensearch.client.opensearch.core.search.Hit;
import org.opensearch.client.opensearch.core.search.HitsMetadata;
import org.opensearch.client.opensearch.core.search.TotalHitsRelation;

/**
 * Class that centralize all the index-related operations used in ContentFactoryIndex
 */
public class ContentFactoryIndexOperationsOS implements ContentFactoryIndexOperations {

    private static final HitsMetadata<Object> ERROR_HIT = HitsMetadata.of(hm -> hm
            .hits(List.of())
            .total(th -> th.value(0L).relation(TotalHitsRelation.Eq))
            .maxScore(0F));

    public static final int OS_TRACK_TOTAL_HITS_DEFAULT = 10000000;
    private static final String[] OS_FIELDS = {"inode", "identifier"};

    private final OSQueryCache queryCache;
    private final OSClientProvider clientProvider;

    public ContentFactoryIndexOperationsOS() {
        this(CacheLocator.getOSQueryCache(), CDIUtils.getBeanThrows(OSClientProvider.class));
    }

    public ContentFactoryIndexOperationsOS(OSQueryCache queryCache, OSClientProvider clientProvider) {
        this.queryCache = queryCache;
        this.clientProvider = clientProvider;
    }

    private final boolean useQueryCache = Lazy.of(
            () -> IndexConfigHelper.getBoolean(OSIndexProperty.CACHE_SEARCH_QUERIES, true)).get();

    private boolean shouldQueryCache() {
        return useQueryCache;
    }

    private boolean shouldQueryCache(final String exceptionMsg) {
        if(!shouldQueryCache() || null == exceptionMsg) {
            return false;
        }
        final String exception = exceptionMsg.toLowerCase();
        return exception.contains("parse_exception") ||
                exception.contains("search_phase_execution_exception");
    }


    /**
     * Whether a failure this provider would otherwise absorb must be raised instead.
     *
     * <p>These read paths historically convert a failure into a legitimate-looking empty result
     * — an empty {@code SearchHits}, the {@code ERROR_HIT} sentinel, {@code -1} for a count, an
     * empty scroll list. The provider then reports success, so the phase router sees nothing to
     * catch and cannot fall back: with OpenSearch unable to answer in Phase 2, a search returned
     * zero results while Elasticsearch held the data the whole time (issue #37413).</p>
     *
     * <p>The change is scoped to Phase 2 on purpose, and the scoping is what makes it safe. In
     * Phase 2 the router catches the raised failure immediately above this class and turns it
     * into a successful Elasticsearch read, so <strong>no caller ever observes a new exception
     * type</strong> — which is why no enumeration of callers relying on empty-instead-of-throw
     * is needed. In every other phase the absorbing behaviour is untouched: phases 0 and 1 do
     * not read from OpenSearch at all, and Phase 3 has no Elasticsearch to fall back to, so
     * raising there would expose every such caller with nothing gained.</p>
     *
     * <p>The one genuine behaviour change: when both engines fail on the same read the caller now
     * receives an error rather than a silent empty result. That is the improvement being asked
     * for — the silent variant is the dangerous one, because a caller cannot tell it apart from
     * "this content type has no content".</p>
     */
    private static boolean mustRaiseForPhase2Fallback() {
        return IndexConfigHelper.isReadEnabled() && !IndexConfigHelper.isMigrationComplete();
    }

    /**
     * If enabled SearchRequests are executed and then cached
     */
    private HitsMetadata<Object> cachedIndexSearch(final SearchRequest searchRequest) {

        final Optional<HitsMetadata<Object>> optionalHits = shouldQueryCache() ? queryCache.get(searchRequest) : Optional.empty();
        if(optionalHits.isPresent()) {
            return optionalHits.get();
        }
        try {
            APILocator.getRequestCostAPI()
                    .incrementCost(Price.ES_QUERY, ContentFactoryIndexOperationsOS.class, "cachedIndexSearch",
                            new Object[]{searchRequest});

            OpenSearchClient client = clientProvider.getClient();
            // the clock is read only when the timing line will be written, so the default level pays nothing
            final long started = Logger.isDebugEnabled(ContentFactoryIndexOperationsOS.class) ? System.nanoTime() : 0L;
            SearchResponse<Object> response = client.search(searchRequest, Object.class);
            Logger.debug(ContentFactoryIndexOperationsOS.class, () -> String.format(
                    "Search on index [%s] took %d ms: %s", String.join(",", searchRequest.index()),
                    (System.nanoTime() - started) / 1_000_000, searchRequest.query()));
            HitsMetadata<Object> hits = response.hits();

            if(shouldQueryCache()) {
                queryCache.put(searchRequest, hits);
            }
            return hits;
        } catch (final OpenSearchException e) {
            final String exceptionMsg = (null != e.getCause() ? e.getCause().getMessage() : e.getMessage());
            Logger.warn(this.getClass(), "----------------------------------------------");
            Logger.warn(this.getClass(), String.format("OpenSearch SEARCH error in index '%s'",
                    (searchRequest.index() != null) ? String.join(",", searchRequest.index()) : "unknown"));
            Logger.warn(this.getClass(), String.format("Thread: %s", Thread.currentThread().getName()));
            Logger.warn(this.getClass(), String.format("OS Query: %s", String.valueOf(searchRequest)));
            Logger.warn(this.getClass(), String.format("Class %s: %s", e.getClass().getName(), exceptionMsg));
            Logger.warn(this.getClass(), "----------------------------------------------");
            if (mustRaiseForPhase2Fallback()) {
                // Not cached: a sentinel stored here would be replayed to every later identical
                // query as a successful empty result, outliving the outage and defeating the
                // fallback even after OpenSearch recovers.
                // Index name and OpenSearch's own reason only. The full SearchRequest is
                // deliberately left out: in Phase 2 the router logs this message at ERROR, and a
                // Lucene query can carry end-user search terms and field values (Constitution
                // Principle III). The request body is still available at DEBUG on the WARN block
                // above for anyone diagnosing a specific query.
                throw new DotRuntimeException(String.format(
                        "OpenSearch search failed on index [%s]: %s",
                        (searchRequest.index() != null) ? String.join(",", searchRequest.index())
                                : "unknown",
                        exceptionMsg), e);
            }
            if(shouldQueryCache(exceptionMsg)) {
                queryCache.put(searchRequest, ERROR_HIT);
            }
            return ERROR_HIT;
        } catch(final IllegalStateException e) {
            // ContentletFactory.rebuildOpenSearchClientIfNeeded(e); // Equivalent to ES method
            Logger.warnAndDebug(ContentFactoryIndexOperationsOS.class, e);
            throw new DotRuntimeException(e);
        } catch (final Exception e) {
            final String errorMsg = String.format("An error occurred when executing the Lucene Query [ %s ] : %s",
                    searchRequest.toString(), e.getMessage());
            Logger.warnAndDebug(ContentFactoryIndexOperationsOS.class, errorMsg, e);
            throw new DotRuntimeException(errorMsg, e);
        }
    }

    /**
     * The track_total_hits parameter allows you to control how the total number of hits should be tracked.
     * The default is set to 10K. This means that requests will count the total hit accurately up to 10,000 hits.
     * If the param is absent from the properties, it still defaults to 10000000. The param can also be set to a true|false
     * if set to true, it'll track as many items as there are. If set to false, no tracking will be performed at all.
     * So it's better if it isn't set to false ever.
     */
    @VisibleForTesting
    @CanIgnoreReturnValue
    public SearchRequest.Builder setTrackHits(final SearchRequest.Builder searchRequestBuilder){
        final int trackTotalHits = IndexConfigHelper.getInt(OSIndexProperty.TRACK_TOTAL_HITS, OS_TRACK_TOTAL_HITS_DEFAULT);
        searchRequestBuilder.trackTotalHits(th -> th.count(trackTotalHits));
        return searchRequestBuilder;
    }

    /**
     * If enabled CountRequest are executed and then cached
     */
    @RequestCost(Price.ES_CACHE)
    public Long cachedIndexCount(final CountRequest countRequest) {

        final Optional<Long> optionalCount = shouldQueryCache() ? queryCache.get(countRequest) : Optional.empty();
        if(optionalCount.isPresent()) {
            return optionalCount.get();
        }
        try {

            APILocator.getRequestCostAPI().incrementCost(Price.ES_COUNT, ContentFactoryIndexOperationsOS.class, "cachedIndexCount",
                    new Object[]{countRequest});

            OpenSearchClient client = clientProvider.getClient();
            // the clock is read only when the timing line will be written, so the default level pays nothing
            final long started = Logger.isDebugEnabled(ContentFactoryIndexOperationsOS.class) ? System.nanoTime() : 0L;
            final CountResponse response = client.count(countRequest);
            Logger.debug(ContentFactoryIndexOperationsOS.class, () -> String.format(
                    "Count on index [%s] took %d ms: %s", String.join(",", countRequest.index()),
                    (System.nanoTime() - started) / 1_000_000, countRequest.query()));
            final long count = response.count();
            if(shouldQueryCache()) {
                queryCache.put(countRequest, count);
            }
            return count;
        } catch (final OpenSearchException e) {
            final String exceptionMsg = (null != e.getCause() ? e.getCause().getMessage() : e.getMessage());
            Logger.warn(this.getClass(), "----------------------------------------------");
            Logger.warn(this.getClass(), String.format("OpenSearch error in index '%s'",countRequest.index()));
            Logger.warn(this.getClass(), String.format("OS Query: %s", countRequest));
            Logger.warn(this.getClass(), String.format("Class %s: %s", e.getClass().getName(), exceptionMsg));
            Logger.warn(this.getClass(), "----------------------------------------------");
            if (mustRaiseForPhase2Fallback()) {
                // Not cached, for the same reason as the search path above.
                // Index name only -- see the search path above for why the request is omitted.
                throw new DotRuntimeException(String.format(
                        "OpenSearch count failed on index [%s]: %s",
                        countRequest.index(), exceptionMsg), e);
            }
            if(shouldQueryCache(exceptionMsg)) {
                queryCache.put(countRequest, -1L);
            }
            return -1L;
        } catch(final IllegalStateException e) {
            Logger.warnAndDebug(ContentFactoryIndexOperationsOS.class, e);
            throw new DotRuntimeException(e);
        } catch (final Exception e) {
            if(ExceptionUtil.causedBy(e, IllegalStateException.class)) {
                // Handle client rebuild if needed
            }
            final String errorMsg = String.format("An error occurred when executing the Lucene Query [ %s ] : %s",
                    countRequest.toString(), e.getMessage());
            Logger.warnAndDebug(ContentFactoryIndexOperationsOS.class, errorMsg, e);
            throw new DotRuntimeException(errorMsg, e);
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SearchHits searchHits(String query, int limit, int offset, String sortBy) {

        // we check the query to figure out which indexes to hit
        final String indexToHit;
        try {
            indexToHit = inferIndexToHit(query);
            if (indexToHit == null) {
                if (mustRaiseForPhase2Fallback()) {
                    // The query itself is omitted -- see cachedIndexSearch below.
                    throw new DotRuntimeException(
                            "Unable to determine which OpenSearch index to query");
                }
                return SearchHits.empty();
            }
        } catch (final Exception e) {
            Logger.error(this, "Can't get indices information.", e);
            if (mustRaiseForPhase2Fallback()) {
                throw new DotRuntimeException(
                        "Can't get OpenSearch indices information: " + e.getMessage(), e);
            }
            return SearchHits.empty();
        }

        return SearchHits.from(
                internalSearchHits(query, limit, offset, sortBy, indexToHit));
    }

    /**
     * Executes an internal search query with the specified parameters, constructs the search request,
     * and applies sorting, pagination, and timeout configurations.
     */
    private HitsMetadata<Object> internalSearchHits(String query, int limit, int offset, String sortBy,
            String indexToHit) {

        SearchRequest.Builder searchRequestBuilder = new SearchRequest.Builder();
        searchRequestBuilder.index(indexToHit);

        // Build the query
        Query searchQuery = createQuery(query, sortBy);
        searchRequestBuilder.query(searchQuery);

        // Set timeout
        searchRequestBuilder.timeout(OSIndexAPIImpl.INDEX_OPERATIONS_TIMEOUT);

        // Set source fields
        searchRequestBuilder.source(src -> src.filter(f -> f.includes(List.of(OS_FIELDS))));

        // Set track total hits
        setTrackHits(searchRequestBuilder);

        if(limit > 0) {
            searchRequestBuilder.size(limit);
        }
        if(offset > 0) {
            searchRequestBuilder.from(offset);
        }

        // Handle sorting
        if(UtilMethods.isSet(sortBy)) {
            addSorting(searchRequestBuilder, sortBy);
        } else {
            searchRequestBuilder.sort(SortOptions.of(so -> so.field(FieldSort.of(fs -> fs
                    .field("moddate").order(SortOrder.Desc).unmappedType(FieldType.Date)))));
        }

        SearchRequest searchRequest = searchRequestBuilder.build();
        return cachedIndexSearch(searchRequest);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public List<String> search(String query, int limit, int offset) {

            final String indexToHit = inferIndexToHit(query);
            SearchRequest.Builder searchRequestBuilder = new SearchRequest.Builder();

            Query searchQuery = createQuery(query, null);
            searchRequestBuilder.query(searchQuery)
                    .index(indexToHit)
                    .size(limit)
                    .from(offset)
                    .source(src -> src.filter(f -> f.includes(List.of(OS_FIELDS))));

            SearchRequest searchRequest = searchRequestBuilder.build();
            final HitsMetadata<Object> hits = cachedIndexSearch(searchRequest);

            return hits.hits().stream()
                    .map(Hit::source)
                    .filter(source -> source instanceof java.util.Map)
                    .map(source -> (java.util.Map<String, Object>) source)
                    .filter(map -> map.get("inode") != null)
                    .map(map -> map.get("inode").toString())
                    .collect(Collectors.toList());

    }

    /**
     * Creates a Query object from the query string and sort parameters.
     *
     * <p><strong>The Lucene query must survive every branch.</strong> The Elasticsearch
     * counterpart ({@code ContentFactoryIndexOperationsES.createSearchSourceBuilder}) keeps it
     * as a {@code post_filter} whenever it swaps the main query for {@code match_all}; the
     * OpenSearch port dropped it on the {@code random} branch and never applied a post-filter at
     * all, so a random-sorted search returned an unfiltered sample of the whole index. Callers
     * then resolved arbitrary documents against the database: {@code IdentifierDateJob} NPE'd on
     * inodes that do not exist and tried to INSERT phantom identifier rows, and any VTL
     * {@code $dotcontent.pull(query, limit, "random")} returned content the query never asked
     * for (issue #36501, D12).</p>
     *
     * <p>Rather than mirroring {@code post_filter}, the random branch wraps the real query inside
     * the {@code function_score}. The hit set and its ordering are identical — {@code post_filter}
     * is only distinguishable when aggregations are in play, and this request carries none — and
     * filtering in query context is cheaper, since scoring only runs on matching documents.</p>
     */
    @VisibleForTesting
    Query createQuery(final String query, final String sortBy) {

        final Query queryString = Query.of(q -> q.queryString(QueryStringQuery.of(qs -> qs.query(query))));

        if(IndexConfigHelper.getBoolean(OSIndexProperty.USE_FILTERS_FOR_SEARCHING, false)
                && sortBy != null && !sortBy.toLowerCase().startsWith("score")) {

            if("random".equals(sortBy)){
                return Query.of(q -> q.functionScore(FunctionScoreQuery.of(fsq -> fsq
                        .query(queryString)
                        .functions(fsf -> fsf.randomScore(RandomScoreFunction.of(rs -> rs)))
                )));
            } else {
                // ES builds match_all + post_filter(query) here; querying directly yields the same
                // hits without the extra clause, so there is nothing to port.
                return queryString;
            }

        } else {
            return queryString;
        }
    }

    /**
     * Adds sorting to the search request builder
     */
    private void addSorting(SearchRequest.Builder searchRequestBuilder, String sortBy) {
        sortBy = sortBy.toLowerCase();

        if(sortBy.startsWith("score")){
            String[] sortByCriteria = sortBy.split("[,|\\s+]");
            String defaultSecondarySort = "moddate";
            SortOrder defaultSecondaryOrder = SortOrder.Desc;

            if(sortByCriteria.length > 2){
                if(sortByCriteria[2].equalsIgnoreCase("desc")) {
                    defaultSecondaryOrder = SortOrder.Desc;
                } else {
                    defaultSecondaryOrder = SortOrder.Asc;
                }
            }
            if(sortByCriteria.length > 1){
                defaultSecondarySort = sortByCriteria[1];
            }

            final String finalDefaultSecondarySort = defaultSecondarySort;
            final SortOrder finalSecondaryOrder = defaultSecondaryOrder;
            // Primary sort by relevance (_score DESC), then the secondary field — mirrors the ES path
            // (ContentFactoryIndexOperationsES.addSorting). Without the _score sort, sortBy=score
            // ordered only by the secondary field, so hit[0] was not the highest-scoring document.
            // unmappedType(Date) keeps the secondary sort from failing on indices where that field
            // is not mapped.
            searchRequestBuilder.sort(SortOptions.of(so -> so.score(sc -> sc.order(SortOrder.Desc))));
            searchRequestBuilder.sort(SortOptions.of(builder ->  builder.field(FieldSort.of(fs -> fs
                    .field(finalDefaultSecondarySort)
                    .order(finalSecondaryOrder)
                    .unmappedType(FieldType.Date)))));

        } else if(!sortBy.startsWith("undefined") && !sortBy.startsWith("undefined_dotraw") && !sortBy.equals("random")
                && !sortBy.equals(SortOrder.Asc.toString())  && !sortBy.equals(SortOrder.Desc.toString())) {
            addBuilderSort(sortBy, searchRequestBuilder);
        }
    }

    /**
     * Adds keyword-field sorts. The public/canonical form remains an unsuffixed field name;
     * accepting an existing {@code _dotraw} suffix is a compatibility path and must not append a
     * second suffix. Thus existing consumers keep the same generated field while callers that
     * historically supplied the mapped field directly no longer target a nonexistent mapping.
     */
    public static void addBuilderSort(@NotNull String sortBy, SearchRequest.Builder searchRequestBuilder) {
        String[] sortByArr = sortBy.split(",");
        for (String sort : sortByArr) {
            String[] x = sort.trim().split(" ");
            SortOrder order = x.length > 1 && x[1].equalsIgnoreCase("desc") ? SortOrder.Desc : SortOrder.Asc;
            final String requestedField = x[0].toLowerCase();
            final String field = requestedField.endsWith("_dotraw")
                    ? requestedField : requestedField + "_dotraw";
            searchRequestBuilder.sort(SortOptions.of(so -> so.field(FieldSort.of(fs -> fs
                    .field(field)
                    .order(order)
                    .unmappedType(FieldType.Keyword)))));
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String inferIndexToHit(String query) {
        String indexNameToHit = null;
        final Optional<VersionedIndices> optional = Try.of(()->APILocator.getVersionedIndicesAPI().loadDefaultVersionedIndices()).getOrElse(Optional.empty());
        if (optional.isEmpty()){
            throw new DotRuntimeException("Unable to load default versioned indices, falling back to default index");
        } else {
            final VersionedIndices versionedIndices = optional.get();
            final Optional<String> live = versionedIndices.live();
            final Optional<String> working = versionedIndices.working();
            if(query.contains("+live:true") && !query.contains("+deleted:true")) {
                if(live.isPresent()){
                    indexNameToHit = live.get();
                } else {
                    Logger.warn(this, "No live index found when inferring index for query: " + query);
                }
            } else {
                if(working.isPresent()){
                    indexNameToHit = working.get();
                } else {
                    Logger.warn(this, "No working index found when inferring index for query: " + query);
                }
            }
            return indexNameToHit;
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public long indexCount(final String query){
         CountRequest countRequest = getCountRequest(query);
         return cachedIndexCount(countRequest);
    }

    @NotNull
    private CountRequest getCountRequest(final String queryString) {
        Query query = Query.of(q -> q.queryString(QueryStringQuery.of(qs -> qs.query(queryString))));

        return CountRequest.of(cr -> cr
                .index(inferIndexToHit(queryString))
                .query(query));
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public PaginatedArrayList<ContentletSearch> indexSearchScroll(String query, String sortBy,
            int scrollBatchSize) {
        final PaginatedArrayList<ContentletSearch> contentletSearchList = new PaginatedArrayList<>();

        // Use the OSContentletScrollImpl inner class to handle all scroll logic
        // Using configurable batch size instead of MAX_LIMIT for better memory management
        try (IndexContentletScroll contentletScroll = createScrollQuery(query, APILocator.systemUser(),
                false, scrollBatchSize, sortBy)) {

            contentletSearchList.setTotalResults(contentletScroll.getTotalHits());

            // Fetch all batches (first batch is returned on first nextBatch() call)
            List<ContentletSearch> batch;
            while ((batch = contentletScroll.nextBatch()) != null && !batch.isEmpty()) {
                contentletSearchList.addAll(batch);
            }

            Logger.debug(this.getClass(),
                    () -> String.format("OS indexSearchScroll completed: totalResults=%d, query=%s",
                            contentletSearchList.getTotalResults(), query));

        } catch (final OpenSearchException e) {
            final String exceptionMsg = (null != e.getCause() ? e.getCause().getMessage() : e.getMessage());
            Logger.warn(this.getClass(), "----------------------------------------------");
            Logger.warn(this.getClass(), String.format("OpenSearch error for query: %s", query));
            Logger.warn(this.getClass(), String.format("Class %s: %s", e.getClass().getName(), exceptionMsg));
            Logger.warn(this.getClass(), "----------------------------------------------");
            if (mustRaiseForPhase2Fallback()) {
                // The Lucene query is omitted here for the same reason.
                throw new DotRuntimeException(
                        "OpenSearch scroll failed: " + exceptionMsg, e);
            }
            return new PaginatedArrayList<>();
        } catch (final IllegalStateException e) {
            Logger.warnAndDebug(ContentFactoryIndexOperationsOS.class, e);
            throw new DotRuntimeException(e);
        } catch (final Exception e) {
            final String errorMsg = String.format("An error occurred when executing the Lucene Query [ %s ] : %s",
                    query, e.getMessage());
            Logger.warnAndDebug(ContentFactoryIndexOperationsOS.class, errorMsg, e);
            throw new DotRuntimeException(errorMsg, e);
        }

        return contentletSearchList;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public IndexContentletScroll createScrollQuery(final String luceneQuery, final User user,
            final boolean respectFrontendRoles, final int batchSize,
            final String sortBy) {
        return new OSContentletScrollImpl(luceneQuery, user, respectFrontendRoles, batchSize, sortBy);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public IndexContentletScroll createScrollQuery(String luceneQuery, User user,
            boolean respectFrontendRoles, int batchSize) {
        return createScrollQuery(luceneQuery, user, respectFrontendRoles, batchSize, "title asc");
    }
}
