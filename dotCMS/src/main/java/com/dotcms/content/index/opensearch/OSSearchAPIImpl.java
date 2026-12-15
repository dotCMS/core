package com.dotcms.content.index.opensearch;

import com.dotcms.cdi.CDIUtils;
import com.dotcms.content.index.SearchAPI;
import com.dotcms.content.index.VersionedIndices;
import com.dotcms.content.index.domain.ContentSearchResponse;
import com.dotcms.content.index.domain.ContentSearchResults;
import com.dotcms.content.index.domain.InvalidSearchQueryException;
import com.dotcms.content.index.domain.QueryRejectedByOpenSearchException;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.DotStateException;
import com.dotmarketing.business.Role;
import com.dotmarketing.common.model.ContentletSearch;
import com.dotmarketing.common.model.ImmutableContentletSearch;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.StringUtils;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.json.JSONArray;
import com.dotmarketing.util.json.JSONException;
import com.dotmarketing.util.json.JSONObject;
import com.google.common.annotations.VisibleForTesting;
import com.liferay.portal.model.User;
import io.vavr.control.Try;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javax.enterprise.context.ApplicationScoped;
import javax.inject.Inject;
import org.opensearch.client.json.JsonpDeserializer;
import org.opensearch.client.json.JsonpMapper;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch.core.SearchResponse;
import org.opensearch.client.opensearch.generic.Body;
import org.opensearch.client.opensearch.generic.Requests;
import org.opensearch.client.opensearch.generic.Response;

/**
 * OpenSearch implementation of {@link SearchAPI}.
 *
 * <p>Executes the same JSON query format used by the Elasticsearch path by forwarding the JSON body
 * verbatim through the low-level (generic) client against the index resolved from
 * {@link com.dotcms.content.index.VersionedIndicesAPI}. The body is sent untouched (rather than
 * round-tripped through the typed {@code SearchRequest} model) so nested sub-aggregations are
 * preserved; see {@link #executeSearch}.</p>
 *
 * <p>Permissions are injected using the same Lucene-based filter logic as the ES path;
 * since the filter is expressed as a JSON query object, it is vendor-neutral.</p>
 */
@ApplicationScoped
public class OSSearchAPIImpl implements SearchAPI {

    /**
     * Response deserializer with the {@code TDocument} bound to {@code Object} (JSON objects become
     * {@code Map}), matching what {@code client.search(request, Object.class)} uses internally. We
     * deserialize the raw response ourselves because the request is sent through the generic client
     * (see {@link #executeSearch}); the bare {@code SearchResponse._DESERIALIZER} has no document
     * deserializer bound and would fail on any hit carrying a {@code _source}.
     */
    private static final JsonpDeserializer<SearchResponse<Object>> SEARCH_RESPONSE_DESERIALIZER =
            SearchResponse.createSearchResponseDeserializer(JsonpDeserializer.of(Object.class));

    private final OSClientProvider clientProvider;

    /** CDI constructor. */
    @Inject
    public OSSearchAPIImpl() {
        this(CDIUtils.getBeanThrows(OSClientProvider.class));
    }

    /** Package-private for testing. */
    OSSearchAPIImpl(final OSClientProvider clientProvider) {
        this.clientProvider = clientProvider;
    }

    // -------------------------------------------------------------------------
    // SearchAPI implementation
    // -------------------------------------------------------------------------

    /**
     * Runs the JSON query on OpenSearch and loads the matching contentlets from the database. The
     * query is lowercased first ({@link #normalizeQuery(String)}).
     *
     * @param query                the JSON search query
     * @param live                 whether to search the live index rather than the working one
     * @param user                 the {@link User} running the search, for permissions
     * @param respectFrontendRoles whether front-end roles apply to the permission check
     * @return the response, with the contentlets it matched
     * @throws DotSecurityException if the user cannot run the search
     * @throws DotDataException     if the search fails
     */
    @Override
    public ContentSearchResults<Contentlet> search(
            final String query,
            final boolean live,
            final User user,
            final boolean respectFrontendRoles)
            throws DotSecurityException, DotDataException {

        final String normalized = query != null ? normalizeQuery(query) : query;

        final ContentSearchResponse resp = searchRaw(normalized, live, user, respectFrontendRoles);
        final ContentSearchResults<Contentlet> results = new ContentSearchResults<>(resp, new ArrayList<>());
        results.setQuery(normalized);
        results.setRewrittenQuery(normalized);

        if (resp.hits() == null) {
            return results;
        }

        final long start = System.currentTimeMillis();
        final List<ContentletSearch> list = new ArrayList<>();

        for (final com.dotcms.content.index.domain.SearchHit sh : resp.hits()) {
            try {
                final Map<String, Object> sourceMap = sh.getSourceAsMap();
                list.add(
                        ImmutableContentletSearch.builder()
                                .inode(sourceMap.get("inode").toString())
                                .build()
                );
            } catch (final Exception e) {
                Logger.error(this, e.getMessage(), e);
            }
        }

        final List<String> inodes = new ArrayList<>();
        for (final ContentletSearch conwrap : list) {
            inodes.add(conwrap.getInode());
        }

        final List<Contentlet> contentlets =
                APILocator.getContentletAPIImpl().findContentlets(inodes);
        for (final Contentlet contentlet : contentlets) {
            if (contentlet.getInode() != null) {
                results.add(contentlet);
            }
        }

        results.setPopulationTook(System.currentTimeMillis() - start);
        return results;
    }

    /**
     * Runs the JSON query on OpenSearch and returns the index response without loading
     * contentlets. The query is lowercased first ({@link #normalizeQuery(String)}).
     *
     * @param query                the JSON search query
     * @param live                 whether to search the live index rather than the working one
     * @param user                 the {@link User} running the search, for permissions
     * @param respectFrontendRoles whether front-end roles apply to the permission check
     * @return the index response
     * @throws DotSecurityException if the user cannot run the search
     * @throws DotDataException     if the query is missing or invalid, or the search fails
     */
    @Override
    public ContentSearchResponse searchRaw(
            final String query,
            final boolean live,
            final User user,
            final boolean respectFrontendRoles)
            throws DotSecurityException, DotDataException {

        if (!UtilMethods.isSet(query)) {
            throw new InvalidSearchQueryException("Search query is null");
        }

        // Normalize the query the same way search() does, so the raw path resolves mixed-case
        // field names (e.g. "contentType" -> the physical lower-case index field "contenttype").
        // Idempotent when the caller already lowercased (search() delegates here after
        // lowercasing). Symmetric with the ES raw path.
        final String normalizedQuery = normalizeQuery(query);

        final JSONObject completeQueryJSON;
        try {
            completeQueryJSON = new JSONObject(normalizedQuery);
            completeQueryJSON.put("_source", new JSONArray("[identifier, inode]"));
        } catch (final JSONException e) {
            // The caller's error, not the cluster's: raised as such so Phase 2 does not retry it on
            // Elasticsearch and log it as an index outage (issue #37637).
            throw new InvalidSearchQueryException("Unable to parse the given query.", e);
        }

        return executeSearch(completeQueryJSON, live, user, respectFrontendRoles, -1, -1, null);
    }

    @Override
    public ContentSearchResponse searchRelated(
            final String contentletIdentifier,
            final String relationshipName,
            final boolean pullParents,
            final boolean live,
            final User user,
            final boolean respectFrontendRoles)
            throws DotDataException, DotSecurityException {

        final Contentlet contentlet =
                APILocator.getContentletAPI().findContentletByIdentifierAnyLanguage(contentletIdentifier);
        return searchRelated(contentlet, relationshipName, pullParents, live, user,
                respectFrontendRoles, -1, -1, null);
    }

    @Override
    public ContentSearchResponse searchRelated(
            final Contentlet contentlet,
            final String relationshipName,
            final boolean pullParents,
            final boolean live,
            final User user,
            final boolean respectFrontendRoles)
            throws DotDataException, DotSecurityException {

        return searchRelated(contentlet, relationshipName, pullParents, live, user,
                respectFrontendRoles, -1, -1, null);
    }

    @Override
    public ContentSearchResponse searchRelated(
            final String contentletIdentifier,
            final String relationshipName,
            final boolean pullParents,
            final boolean live,
            final User user,
            final boolean respectFrontendRoles,
            final int limit,
            final int offset,
            final String sortBy)
            throws DotDataException, DotSecurityException {

        final Contentlet contentlet =
                APILocator.getContentletAPI().findContentletByIdentifierAnyLanguage(contentletIdentifier);
        return searchRelated(contentlet, relationshipName, pullParents, live, user,
                respectFrontendRoles, limit, offset, sortBy);
    }

    @Override
    public ContentSearchResponse searchRelated(
            final Contentlet contentlet,
            final String relationshipName,
            final boolean pullParents,
            final boolean live,
            final User user,
            final boolean respectFrontendRoles,
            final int limit,
            final int offset,
            final String sortBy)
            throws DotDataException, DotSecurityException {

        final JSONObject completeQueryJSON =
                buildRelatedQuery(contentlet, relationshipName, pullParents);
        return executeSearch(completeQueryJSON, false, user, respectFrontendRoles,
                limit, offset, sortBy);
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private JSONObject buildRelatedQuery(
            final Contentlet contentlet,
            final String relationshipName,
            final boolean pullParents) {
        final JSONObject criteriaMap = new JSONObject();
        try {
            if (pullParents) {
                criteriaMap.put("_source", "identifier");
                criteriaMap.put("query", new JSONObject().put("match",
                        Map.of(relationshipName.toLowerCase(), contentlet.getIdentifier())));
            } else {
                criteriaMap.put("_source", relationshipName.toLowerCase());
                criteriaMap.put("query",
                        new JSONObject().put("match", Map.of("inode", contentlet.getInode())));
            }
        } catch (final JSONException e) {
            throw new DotStateException("Unable to build related query.", e);
        }
        return new JSONObject(criteriaMap.toString());
    }

    /**
     * Executes a search against the active OpenSearch index, applying permissions and sorting.
     *
     * <p>The full JSON body (query, aggs, _source, from, size, sort, etc.) is forwarded verbatim to
     * OpenSearch via the low-level (generic) client against the resolved index, then the response is
     * deserialized with {@link SearchResponse#_DESERIALIZER}. The body is intentionally <b>not</b>
     * round-tripped through the typed {@code SearchRequest} model: that model drops nested
     * sub-aggregations (the sibling {@code "aggs"} of a bucket aggregation), which would silently
     * strip a {@code top_hits} nested under a {@code terms} aggregation (#36026).</p>
     */
    private ContentSearchResponse executeSearch(
            final JSONObject queryJson,
            final boolean live,
            final User user,
            final boolean respectFrontendRoles,
            final int limit,
            final int offset,
            final String sortBy)
            throws DotSecurityException, DotDataException {

        final String indexToHit = resolveIndex(live);

        if (user == null && !respectFrontendRoles) {
            throw new DotSecurityException(
                    "You must specify a user if you are not respecting frontend roles");
        }

        applyPermissionsFilter(queryJson, user, respectFrontendRoles);

        // Override pagination from parameters
        try {
            if (limit > 0) {
                queryJson.put("size", limit);
            }
            if (offset > 0) {
                queryJson.put("from", offset);
            }
        } catch (final JSONException e) {
            throw new DotStateException("Unable to set pagination params.", e);
        }

        // sortBy extends the body's sort clause. Applied directly on the JSON body (see below) so the
        // raw query — including any nested aggregations — reaches OpenSearch untouched.
        if (UtilMethods.isSet(sortBy)) {
            applySortBy(queryJson, sortBy);
        }

        final OpenSearchClient client = clientProvider.getClient();
        final JsonpMapper mapper = client._transport().jsonpMapper();

        // Forward the query body verbatim through the low-level (generic) client instead of
        // round-tripping it through the typed SearchRequest model. The opensearch-java request model
        // does not carry nested sub-aggregations: the sibling "aggs" key on a bucket aggregation is
        // dropped by the Aggregation deserializer, so a typed round-trip silently strips, e.g., a
        // top_hits nested under a terms aggregation (#36026). typed_keys=true is required so the
        // aggregation results in the response carry their type prefix and can be deserialized.
        try (final Response response = client.generic().execute(Requests.builder()
                .method("POST")
                .endpoint("/" + indexToHit + "/_search")
                .query(Map.of("typed_keys", "true"))
                .json(queryJson.toString())
                .build())) {

            final int status = response.getStatus();
            final Body body = response.getBody().orElseThrow(() -> new DotStateException(
                    "OS search returned an empty body (HTTP " + status + ")"));

            if (status < 200 || status >= 300) {
                throw searchFailure(status, body.bodyAsString());
            }

            try (final InputStream is = body.body();
                 final jakarta.json.stream.JsonParser parser =
                         mapper.jsonProvider().createParser(is)) {
                final SearchResponse<Object> searchResponse =
                        SEARCH_RESPONSE_DESERIALIZER.deserialize(parser, mapper);
                return ContentSearchResponse.from(searchResponse);
            }

        } catch (final IOException e) {
            throw new DotStateException("OS search execution failed: " + e.getMessage(), e);
        }
    }

    /**
     * OpenSearch error types that mean it could not parse the request: the query JSON is malformed,
     * or uses syntax OpenSearch does not accept — possibly older syntax Elasticsearch 7 still does.
     */
    private static final Set<String> MALFORMED_REQUEST_ERRORS = Set.of(
            "parsing_exception", "x_content_parse_exception", "json_parse_exception",
            "json_e_o_f_exception");

    /**
     * The query as {@link #search} and {@link #searchRaw} run it: lowercased so mixed-case field
     * names match the lowercased index, except the Lucene operators ({@code AND}, {@code OR},
     * {@code NOT}, {@code TO}) and the values of {@code "format"} members, whose case is meaning
     * ({@code yyyy-MM} is not {@code yyyy-mm}). The Elasticsearch search does the same.
     *
     * @param query the JSON search query
     * @return the query to run
     */
    static String normalizeQuery(final String query) {
        return StringUtils.lowercaseJsonQueryExceptFormats(query,
                com.dotcms.content.elasticsearch.business.ESContentFactoryImpl.LUCENE_RESERVED_KEYWORDS_REGEX);
    }

    /**
     * The exception for a search OpenSearch answered with a non-2xx status.
     *
     * <p>An HTTP 400 whose top-level error and every root cause are parse failures
     * ({@link #MALFORMED_REQUEST_ERRORS}) is raised as {@link QueryRejectedByOpenSearchException}.
     * Phase 2 still retries it on Elasticsearch — Elasticsearch 7 accepts syntax OpenSearch 3
     * dropped, so the query may well succeed there — but logs it as a query that will fail at
     * Phase 3 instead of blaming the index (issue #37637).</p>
     *
     * <p>Every other failure stays a plain {@link DotStateException}: a 400 from a shard
     * ({@code query_shard_exception}, {@code search_phase_execution_exception}), which a
     * well-formed query can draw from an OpenSearch mapping that has not caught up; a body that
     * cannot be read; and every other status.</p>
     */
    static DotStateException searchFailure(final int status, final String body) {
        final String message = "OS search failed: HTTP " + status + " — " + body;
        return status == 400 && isMalformedRequest(body)
                ? new QueryRejectedByOpenSearchException(message)
                : new DotStateException(message);
    }

    /** Whether an OpenSearch error body reports only parse failures of the request itself. */
    private static boolean isMalformedRequest(final String body) {
        try {
            final JSONObject error = new JSONObject(body).getJSONObject("error");
            if (!MALFORMED_REQUEST_ERRORS.contains(error.optString("type"))) {
                return false;
            }
            final JSONArray rootCauses = error.optJSONArray("root_cause");
            if (null == rootCauses) {
                return true;
            }
            for (int i = 0; i < rootCauses.length(); i++) {
                if (!MALFORMED_REQUEST_ERRORS.contains(
                        rootCauses.getJSONObject(i).optString("type"))) {
                    return false;
                }
            }
            return true;
        } catch (final RuntimeException e) {
            // JSONException is a RuntimeException: any unreadable body lands here.
            return false;
        }
    }

    /**
     * Appends a {@code sortBy} clause (e.g. {@code "title desc, moddate asc"}) to the query JSON's
     * {@code sort} array, mirroring {@link ContentFactoryIndexOperationsOS#addBuilderSort} but on the
     * raw JSON body: each field sorts on its {@code _dotraw} keyword variant with
     * {@code unmapped_type=keyword}. Any pre-existing {@code sort} in the body is preserved.
     */
    private void applySortBy(final JSONObject queryJson, final String sortBy) {
        try {
            final Object existing = queryJson.has("sort") ? queryJson.get("sort") : null;
            final JSONArray sortArray =
                    existing instanceof JSONArray ? (JSONArray) existing : new JSONArray();
            if (existing != null && !(existing instanceof JSONArray)) {
                sortArray.put(existing); // normalize a single object/string sort into an array
            }
            for (final String sort : sortBy.split(",")) {
                final String[] parts = sort.trim().split(" ");
                final String order =
                        parts.length > 1 && parts[1].equalsIgnoreCase("desc") ? "desc" : "asc";
                sortArray.put(new JSONObject().put(parts[0].toLowerCase() + "_dotraw",
                        new JSONObject().put("order", order).put("unmapped_type", "keyword")));
            }
            queryJson.put("sort", sortArray);
        } catch (final JSONException e) {
            throw new DotStateException("Unable to apply sortBy to OS query.", e);
        }
    }

    private String resolveIndex(final boolean live) {
        final Optional<VersionedIndices> optional = Try
                .of(() -> APILocator.getVersionedIndicesAPI().loadDefaultVersionedIndices())
                .getOrElse(Optional.empty());

        if (optional.isEmpty()) {
            throw new com.dotmarketing.exception.DotRuntimeException(
                    "Unable to load versioned indices for OS search");
        }

        final VersionedIndices indices = optional.get();
        if (live) {
            return indices.live().orElseThrow(
                    () -> new com.dotmarketing.exception.DotRuntimeException(
                            "No live index found for OS search"));
        }
        return indices.working().orElseThrow(
                () -> new com.dotmarketing.exception.DotRuntimeException(
                        "No working index found for OS search"));
    }

    /**
     * Adds the permission filter to a raw query for every non-administrator user, combining it
     * with the query the caller sent. Administrators are left untouched.
     *
     * <p>The filter is built on the server side from the user's roles. Nothing in the request
     * body takes part in the decision, so a caller cannot influence whether it is applied.</p>
     *
     * @param queryJson            the raw query body, modified in place
     * @param user                 the user the search runs as
     * @param respectFrontendRoles whether front-end roles count towards the permission check
     * @return the same {@code queryJson}, so callers and tests can read the body that will be sent
     * @throws DotDataException if the roles of the user cannot be loaded
     * @throws DotSecurityException if the permission clauses cannot be built for the user
     */
    @VisibleForTesting
    static JSONObject applyPermissionsFilter(final JSONObject queryJson, final User user,
            final boolean respectFrontendRoles) throws DotDataException, DotSecurityException {

        List<Role> roles = new ArrayList<>();
        boolean isAdmin = false;
        if (user != null) {
            if (!APILocator.getRoleAPI().doesUserHaveRole(user,
                    APILocator.getRoleAPI().loadCMSAdminRole())) {
                roles = APILocator.getRoleAPI().loadRolesForUser(user.getUserId());
            } else {
                isAdmin = true;
            }
        }

        final StringBuffer perms = new StringBuffer();
        if (!isAdmin) {
            final ContentletAPI contentletAPI = APILocator.getContentletAPIImpl();
            contentletAPI.addPermissionsToQuery(perms, user, roles, respectFrontendRoles);
            // Secondary category-permission filter: mirror the ES path
            // (ESContentletAPIImpl.applyPermissionsToQuery). Without this the categoryperms:
            // clause is never added under OS, so content restricted by category read permissions
            // leaks to users who lack the category role (Phase 3 permission-filter gap).
            contentletAPI.addCategoryPermissionsToQuery(perms, user, roles, respectFrontendRoles);
        }

        if (perms.length() > 0) {
            try {
                final JSONObject permissionsFilter = new JSONObject().put("query_string",
                        new JSONObject().put("query", perms.toString().trim()));
                JSONArray boolFilters = new JSONArray("[" + permissionsFilter + "]");

                if (queryJson.has("query")) {
                    final JSONObject currentQueryJSON =
                            new JSONObject(queryJson.getJSONObject("query").toString());
                    boolFilters =
                            new JSONArray("[" + permissionsFilter + "," + currentQueryJSON + "]");
                }

                final JSONObject filteredJSON = new JSONObject().put("bool",
                        new JSONObject().put("must", new JSONObject().put("bool",
                                new JSONObject().put("must", boolFilters))));
                queryJson.put("query", filteredJSON);
            } catch (final JSONException e) {
                throw new DotStateException("Unable to apply permissions to OS query.", e);
            }
        }

        return queryJson;
    }
}
