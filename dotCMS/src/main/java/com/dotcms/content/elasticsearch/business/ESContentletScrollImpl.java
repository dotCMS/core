package com.dotcms.content.elasticsearch.business;

import static com.dotcms.content.elasticsearch.business.ContentFactoryIndexOperationsES.addBuilderSort;
import static com.dotcms.content.elasticsearch.business.ESIndexAPI.INDEX_OPERATIONS_TIMEOUT_IN_MS;

import com.dotcms.content.elasticsearch.util.RestHighLevelClientProvider;
import com.dotcms.content.index.IndexContentletScroll;
import com.dotcms.content.index.domain.SearchHit;
import com.dotcms.content.index.domain.SearchHits;
import com.dotmarketing.common.model.ContentletSearch;
import com.dotmarketing.common.model.ImmutableContentletSearch;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PaginatedArrayList;
import com.dotmarketing.util.UtilMethods;
import com.liferay.portal.model.User;
import io.vavr.Lazy;
import io.vavr.control.Try;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.elasticsearch.action.search.ClearScrollRequest;
import org.elasticsearch.action.search.SearchRequest;
import org.elasticsearch.action.search.SearchResponse;
import org.elasticsearch.action.search.SearchScrollRequest;
import org.elasticsearch.client.RequestOptions;
import org.elasticsearch.client.RestHighLevelClient;
import org.elasticsearch.common.unit.TimeValue;
import org.elasticsearch.search.builder.SearchSourceBuilder;
import org.elasticsearch.search.sort.SortOrder;

/**
 * Private implementation of ESContentletScroll that encapsulates all ElasticSearch
 * Scroll API logic in one place.
 */
class ESContentletScrollImpl implements IndexContentletScroll {

    private static final Lazy<Integer> SCROLL_KEEP_ALIVE_MINUTES = Lazy.of(() ->
            Config.getIntProperty("ES_SCROLL_KEEP_ALIVE_MINUTES", 5));
    private static final Lazy<Integer> SCROLL_BATCH_SIZE = Lazy.of(() ->
            Config.getIntProperty("ES_SCROLL_BATCH_SIZE", 1000));

    // State fields
    private String scrollId;
    private long totalHits = 0;
    private boolean hasMoreResults = false;
    private boolean firstBatchReturned = false;
    private List<ContentletSearch> firstBatch;
    private RestHighLevelClient esClient;
    private ContentFactoryIndexOperationsES indexOperations;

    /**
     * Creates a new scroll query instance and initializes the scroll context.
     * The first batch is fetched immediately and cached for the first {@link #nextBatch()} call.
     *
     * @param luceneQuery Lucene query string
     * @param user User for permission checking (only used during initialization)
     * @param respectFrontendRoles Whether to respect frontend roles (only used during initialization)
     * @param batchSize Number of results to retrieve per batch
     * @param sortBy Sort criteria (e.g., "title asc", "moddate desc")
     * @throws DotRuntimeException if scroll initialization fails
     */
    ESContentletScrollImpl(final String luceneQuery, final User user, final boolean respectFrontendRoles,
            final int batchSize, final String sortBy) {
        this.esClient = RestHighLevelClientProvider.getInstance().getClient();
        this.indexOperations = new ContentFactoryIndexOperationsES();

        // Initialize scroll and fetch first batch
        this.firstBatch = Try.of(() -> {
            // Translate a query to ES format using the service
            final TranslatedQuery translatedQuery = TranslatedQuery.translateQuery(luceneQuery, sortBy);
            final String formattedQuery = LuceneQueryDateTimeFormatter
                    .findAndReplaceQueryDates(translatedQuery.getQuery());

            // Determine which index to query using the service
            final String indexToHit = indexOperations.inferIndexToHit(luceneQuery);

            // Build search request using the service
            final SearchSourceBuilder sourceBuilder = indexOperations.createSearchSourceBuilder(formattedQuery, sortBy);
            sourceBuilder.timeout(TimeValue.timeValueMillis(INDEX_OPERATIONS_TIMEOUT_IN_MS));
            sourceBuilder.size(batchSize);

            // Apply sorting using the service
            applySorting(sortBy, sourceBuilder);

            final SearchRequest searchRequest = new SearchRequest()
                    .indices(indexToHit)
                    .source(sourceBuilder)
                    .scroll(TimeValue.timeValueMinutes(SCROLL_KEEP_ALIVE_MINUTES.get()));

            // Execute initial search
            final SearchResponse response = esClient.search(searchRequest, RequestOptions.DEFAULT);
            checkResponse(response);
            final org.elasticsearch.search.SearchHits esSearchHits = response.getHits();

            // Convert to domain SearchHits
            final SearchHits searchHits = SearchHits.from(esSearchHits);
            this.totalHits = Objects.requireNonNull(searchHits.getTotalHits()).value();

            // Convert hits to ContentletSearch
            final List<ContentletSearch> results = getContentletSearchFromSearchHits(searchHits);
            this.hasMoreResults = (searchHits.getHits() != null && !searchHits.getHits().isEmpty());

            Logger.debug(this.getClass(),
                    () -> String.format("Scroll initialized: scrollId=%s, totalHits=%d, firstBatchSize=%d",
                            scrollId, totalHits, results.size()));

            return results;

        }).getOrElseThrow(e -> {
            close();
            if (e instanceof DotRuntimeException) {
                return (DotRuntimeException) e;
            }
            return new DotRuntimeException("Error initializing scroll API: " + e.getMessage(), e);
        });
    }

    /** Returns the next batch, rejecting an incomplete search result. */
    @Override
    public List<ContentletSearch> nextBatch() throws DotDataException {
        if (!firstBatchReturned) {
            firstBatchReturned = true;
            final List<ContentletSearch> batch = firstBatch;
            firstBatch = null;
            return batch;
        }

        // No more results
        if (!hasMoreResults) {
            return new ArrayList<>();
        }

        // Fetch the next batch from the scroll
        return Try.of(() -> {
            final SearchScrollRequest scrollRequest = new SearchScrollRequest(scrollId)
                    .scroll(TimeValue.timeValueMinutes(SCROLL_KEEP_ALIVE_MINUTES.get()));

            final SearchResponse response = esClient.scroll(scrollRequest, RequestOptions.DEFAULT);
            checkResponse(response);
            final org.elasticsearch.search.SearchHits esSearchHits = response.getHits();

            // Convert to domain SearchHits
            final SearchHits searchHits = SearchHits.from(esSearchHits);
            final List<ContentletSearch> results = getContentletSearchFromSearchHits(searchHits);
            this.hasMoreResults = (searchHits.getHits() != null && !searchHits.getHits().isEmpty());

            Logger.debug(this.getClass(),
                    () -> String.format("Scroll next batch: batchSize=%d, hasMore=%b",
                            results.size(), hasMoreResults));

            return results;

        }).getOrElseThrow(e -> {
            if (e instanceof DotDataException) {
                return (DotDataException) e;
            }
            return new DotDataException("Error continuing scroll API: " + e.getMessage(), e);
        });
    }

    /** Keeps the newest cursor ID so even a failed response can be cleared. */
    private void checkResponse(final SearchResponse response) {
        final String responseId = response.getScrollId();
        if (responseId != null) {
            scrollId = responseId;
        }
        if (response.isTimedOut() || response.getFailedShards() > 0) {
            throw new DotRuntimeException("Content scroll returned an incomplete search result");
        }
    }

    @Override
    public long getTotalHits() {
        return totalHits;
    }

    @Override
    public boolean hasMoreResults() {
        // If we haven't returned the first batch yet and it has results, there are more
        if (!firstBatchReturned && firstBatch != null && !firstBatch.isEmpty()) {
            return true;
        }
        return hasMoreResults;
    }

    @Override
    public void close() {
        if (scrollId != null && esClient != null) {
            Try.run(() -> {
                final ClearScrollRequest clearScrollRequest = new ClearScrollRequest();
                clearScrollRequest.addScrollId(scrollId);
                esClient.clearScroll(clearScrollRequest, RequestOptions.DEFAULT);
                Logger.debug(this.getClass(), () -> "Cleared scroll context: " + scrollId);
            }).onFailure(e ->
                    Logger.error(this.getClass(), "Error clearing scroll context: " + e.getMessage(), e)
            );
            scrollId = null;
        }
    }


    private List<ContentletSearch> getContentletSearchFromSearchHits(final SearchHits searchHits) {
        PaginatedArrayList<ContentletSearch> list=new PaginatedArrayList<>();
        list.setTotalResults(searchHits.getTotalHits().value());

        for (SearchHit sh : searchHits.getHits()) {
            try{
                Map<String, Object> sourceMap = sh.getSourceAsMap();
                list.add(ImmutableContentletSearch.builder()
                        .id(sh.getId())
                        .index(sh.getIndex())
                        .identifier(sourceMap.get("identifier").toString())
                        .inode(sourceMap.get("inode").toString())
                        .score(sh.getScore())
                        .build());
            }
            catch(Exception e){
                Logger.error(this,e.getMessage(),e);
                throw e;
            }

        }
        return list;
    }

    /**
     * Applies sorting to the search source builder based on sortBy parameter.
     */
    private void applySorting(String sortBy, SearchSourceBuilder searchSourceBuilder) {
        if (UtilMethods.isSet(sortBy)) {
            sortBy = sortBy.toLowerCase();

            if (sortBy.startsWith("score")) {
                String[] sortByCriteria = sortBy.split("[,|\\s+]");
                String defaultSecondarySort = "moddate";
                SortOrder defaultSecondaryOrder = SortOrder.DESC;

                if (sortByCriteria.length > 2) {
                    defaultSecondaryOrder = sortByCriteria[2].equalsIgnoreCase("desc")
                            ? SortOrder.DESC : SortOrder.ASC;
                }
                if (sortByCriteria.length > 1) {
                    defaultSecondarySort = sortByCriteria[1];
                }

                searchSourceBuilder.sort("_score", SortOrder.DESC);
                searchSourceBuilder.sort(defaultSecondarySort, defaultSecondaryOrder);
            } else if (!sortBy.startsWith("undefined") && !sortBy.startsWith("undefined_dotraw")
                    && !sortBy.equals("random")) {
                addBuilderSort(sortBy, searchSourceBuilder);
            }
        } else {
            searchSourceBuilder.sort("moddate", SortOrder.DESC);
        }
    }

}

