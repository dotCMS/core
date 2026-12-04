package com.dotcms.content.index.migration.drift;

import com.dotcms.content.index.migration.drift.DriftCursor.OsKey;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch._types.SortOptions;
import org.opensearch.client.opensearch._types.SortOrder;
import org.opensearch.client.opensearch._types.Time;
import org.opensearch.client.opensearch._types.mapping.FieldType;
import org.opensearch.client.opensearch._types.query_dsl.FieldAndFormat;
import org.opensearch.client.opensearch._types.query_dsl.Query;
import org.opensearch.client.opensearch.core.SearchRequest;

/**
 * Builds the OpenSearch requests of a drift walk and checks their answers. Kept apart from the
 * client so the exact shape of each request can be tested without a cluster.
 *
 * <p>Every search reads no {@code _source} and carries {@code cancel_after_time_interval}, so
 * OpenSearch stops the search on its side if drift has already given up on it. None tracks total hits
 * except the orphan count, a {@code size: 0} search that needs the exact total.</p>
 */
public final class DriftOpenSearchRequests {

    /** Keyword holding the lower-cased identifier. */
    public static final String IDENTIFIER_FIELD = "identifier_dotraw";
    /** Numeric language id. */
    public static final String LANGUAGE_FIELD = "languageid";
    /** Variant id. */
    public static final String VARIANT_FIELD = "variant";
    /** Keyword holding the lower-cased inode. */
    public static final String INODE_FIELD = "inode_dotraw";
    /** Content type variable of the document. */
    public static final String CONTENT_TYPE_FIELD = "contenttype";

    private DriftOpenSearchRequests() {
    }

    /**
     * The page step's lookup: the given ids, returning only their indexed inode.
     *
     * @param index       the physical index
     * @param ids         at most one window of document ids
     * @param cancelAfter how long OpenSearch may run the search before cancelling it
     * @return the request
     */
    public static SearchRequest idsLookup(final String index, final List<String> ids,
            final Duration cancelAfter) {
        return cheapSearch(index, ids.size(), cancelAfter)
                .query(q -> q.ids(i -> i.values(ids)))
                .docvalueFields(FieldAndFormat.of(f -> f.field(INODE_FIELD)))
                .build();
    }

    /**
     * One reverse page: documents that have an identifier, in key order, after {@code after}.
     *
     * @param index       the physical index
     * @param after       the sort values to resume after, or null for the first page
     * @param filters     the call's filters ({@code contentType} becomes a term filter)
     * @param size        how many hits to ask for
     * @param cancelAfter how long OpenSearch may run the search before cancelling it
     * @return the request
     */
    public static SearchRequest reversePage(final String index, final OsKey after,
            final DriftFilters filters, final int size, final Duration cancelAfter) {
        final SearchRequest.Builder request = cheapSearch(index, size, cancelAfter)
                .query(q -> q.bool(b -> b.filter(withIdentifier(filters))))
                .sort(sortOn(IDENTIFIER_FIELD, FieldType.Keyword),
                        sortOn(LANGUAGE_FIELD, FieldType.Long),
                        sortOn(VARIANT_FIELD, FieldType.Keyword),
                        sortOn(INODE_FIELD, FieldType.Keyword));
        if (after != null) {
            request.searchAfter(FieldValue.of(after.identifier()), FieldValue.of(after.languageId()),
                    FieldValue.of(after.variant()), FieldValue.of(after.inode()));
        }
        return request.build();
    }

    /**
     * Counts the documents without {@code identifier_dotraw}: a search for no hits that counts them
     * exactly, so that it carries a server-side cancel like every other drift request.
     *
     * @param index       the physical index
     * @param filters     the call's filters
     * @param cancelAfter how long OpenSearch may run the search before cancelling it
     * @return the request
     */
    public static SearchRequest orphanCount(final String index, final DriftFilters filters,
            final Duration cancelAfter) {
        return cheapSearch(index, 0, cancelAfter)
                .trackTotalHits(t -> t.enabled(true))
                .query(withoutIdentifier(filters))
                .build();
    }

    /**
     * Asks whether the index exists: a {@code _search} that matches nothing, so it is as cheap and as
     * cancellable as every other drift request.
     *
     * @param index       the physical index
     * @param cancelAfter how long OpenSearch may run the search before cancelling it
     * @return the request
     */
    public static SearchRequest existsProbe(final String index, final Duration cancelAfter) {
        // A missing index answers index_not_found; an existing one answers instantly with no hits.
        return cheapSearch(index, 0, cancelAfter)
                .query(Query.of(q -> q.matchNone(m -> m)))
                .build();
    }

    /**
     * Reads documents without {@code identifier_dotraw}.
     *
     * @param index       the physical index
     * @param filters     the call's filters
     * @param size        how many to read
     * @param cancelAfter how long OpenSearch may run the search before cancelling it
     * @return the request
     */
    public static SearchRequest orphanPage(final String index, final DriftFilters filters,
            final int size, final Duration cancelAfter) {
        return cheapSearch(index, size, cancelAfter)
                .query(withoutIdentifier(filters))
                .docvalueFields(FieldAndFormat.of(f -> f.field(INODE_FIELD)))
                .build();
    }

    /**
     * Reads the four sort values OpenSearch returned with a reverse hit.
     *
     * @param sort the hit's {@code sort} array
     * @return the key
     */
    public static OsKey keyOf(final List<FieldValue> sort) {
        if (sort == null || sort.size() != 4) {
            throw new DriftException(DriftException.Kind.UNAVAILABLE,
                    "OpenSearch returned a document without its four sort values.");
        }
        return new OsKey(text(sort.get(0)), number(sort.get(1)), text(sort.get(2)),
                text(sort.get(3)));
    }

    /**
     * Rejects a partial answer, so that documents a shard did not return are never reported as
     * missing.
     *
     * @param timedOut     the response's {@code timed_out}
     * @param failedShards the response's failed shard count
     * @throws DriftException of kind {@link DriftException.Kind#UNAVAILABLE} when the answer is partial
     */
    public static void checkComplete(final boolean timedOut, final int failedShards) {
        if (timedOut) {
            throw new DriftException(DriftException.Kind.UNAVAILABLE,
                    "OpenSearch timed out before answering completely; try again later.");
        }
        if (failedShards > 0) {
            throw new DriftException(DriftException.Kind.UNAVAILABLE, "OpenSearch could not search "
                    + failedShards + " shard(s), so the answer would be incomplete; try again later.");
        }
    }

    /** A search that reads no {@code _source}, does not count hits and is cancelled server-side. */
    private static SearchRequest.Builder cheapSearch(final String index, final int size,
            final Duration cancelAfter) {
        return new SearchRequest.Builder()
                .index(index)
                .size(size)
                .source(src -> src.fetch(false))
                .trackTotalHits(t -> t.enabled(false))
                .cancelAfterTimeInterval(Time.of(t -> t.time(cancelAfter.toMillis() + "ms")));
    }

    /** {@code identifier_dotraw} exists, plus the content type term when one was given. */
    private static List<Query> withIdentifier(final DriftFilters filters) {
        final List<Query> clauses = new ArrayList<>(2);
        clauses.add(Query.of(q -> q.exists(e -> e.field(IDENTIFIER_FIELD))));
        contentTypeTerm(filters, clauses);
        return clauses;
    }

    /** {@code identifier_dotraw} does not exist, plus the content type term when one was given. */
    private static Query withoutIdentifier(final DriftFilters filters) {
        final List<Query> filter = new ArrayList<>(1);
        contentTypeTerm(filters, filter);
        return Query.of(q -> q.bool(b -> b.filter(filter)
                .mustNot(m -> m.exists(e -> e.field(IDENTIFIER_FIELD)))));
    }

    /** The index stores the content type lower-cased, so the term is lower-cased too. */
    private static void contentTypeTerm(final DriftFilters filters, final List<Query> clauses) {
        if (filters.hasContentType()) {
            final String type = filters.contentType().toLowerCase(Locale.ROOT);
            clauses.add(Query.of(q -> q.term(t -> t.field(CONTENT_TYPE_FIELD)
                    .value(FieldValue.of(type)))));
        }
    }

    /** Ascending sort on a field, tolerating an index where the field is not mapped. */
    private static SortOptions sortOn(final String field, final FieldType unmappedType) {
        return SortOptions.of(o -> o.field(f -> f.field(field).order(SortOrder.Asc)
                .unmappedType(unmappedType)));
    }

    private static String text(final FieldValue value) {
        return value.isString() ? value.stringValue() : String.valueOf(value._get());
    }

    private static long number(final FieldValue value) {
        if (value.isLong()) {
            return value.longValue();
        }
        if (value.isDouble()) {
            return (long) value.doubleValue();
        }
        return Long.parseLong(text(value));
    }
}
