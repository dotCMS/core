package com.dotcms.content.index.domain;

import static org.junit.Assert.assertEquals;

import com.dotcms.rendering.velocity.viewtools.JSONTool;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import org.elasticsearch.action.search.SearchResponse;
import org.elasticsearch.client.RestHighLevelClient;
import org.elasticsearch.common.xcontent.DeprecationHandler;
import org.elasticsearch.common.xcontent.NamedXContentRegistry;
import org.elasticsearch.common.xcontent.XContentParser;
import org.elasticsearch.common.xcontent.XContentType;
import org.elasticsearch.search.aggregations.bucket.terms.Terms;
import org.junit.BeforeClass;
import org.junit.Test;
import org.opensearch.client.opensearch._types.aggregations.LongTermsBucket;

/**
 * A {@code terms} aggregation on a {@code long} or {@code date} field must give templates the same
 * bucket key whichever engine answered. Since opensearch-java 3.x, {@code LongTermsBucket.key()} is a
 * {@code LongTermsBucketKey} union instead of a String, and the OpenSearch factory turned it into
 * text with {@code String.valueOf}, so every key printed as the union's class name (#39107).
 *
 * <p>Each test builds the same response twice: as Elasticsearch's own types (what Phase 0 serves)
 * and as the bucket OpenSearch returns (what Phase 3 serves), and compares what a template prints.</p>
 */
public class LongTermsBucketKeyTest {

    /** 2026-02-26T15:26:27Z as epoch-milliseconds. */
    private static final long MOD_DATE = 1772119587000L;

    /** The date Elasticsearch and OpenSearch format for {@link #MOD_DATE} (the mapping's default format). */
    private static final String MOD_DATE_TEXT = "2026-02-26T15:26:27.000Z";

    /** The largest {@code unsigned_long} value, which does not fit a Java {@code long}. */
    private static final String MAX_UNSIGNED = "18446744073709551615";

    /** Terms on a date field (key plus key_as_string) and on a long field (key only). */
    private static final String ES_RESPONSE = "{\"took\":5,\"timed_out\":false,"
            + "\"_shards\":{\"total\":1,\"successful\":1,\"skipped\":0,\"failed\":0},"
            + "\"hits\":{\"total\":{\"value\":5,\"relation\":\"eq\"},\"max_score\":null,\"hits\":[]},"
            + "\"aggregations\":{"
            + "\"lterms#by_date\":{\"doc_count_error_upper_bound\":0,\"sum_other_doc_count\":0,"
            + "\"buckets\":[{\"key\":" + MOD_DATE + ",\"key_as_string\":\"" + MOD_DATE_TEXT
            + "\",\"doc_count\":3}]},"
            + "\"lterms#by_lang\":{\"doc_count_error_upper_bound\":0,\"sum_other_doc_count\":0,"
            + "\"buckets\":[{\"key\":1,\"doc_count\":2}]},"
            + "\"dterms#by_score\":{\"doc_count_error_upper_bound\":0,\"sum_other_doc_count\":0,"
            + "\"buckets\":[{\"key\":1.5,\"doc_count\":1}]}"
            + "}}";

    private static SearchResponse es;

    /** Parses {@link #ES_RESPONSE} into Elasticsearch's own types, as the high-level client does. */
    @BeforeClass
    public static void parseElasticsearchResponse() throws Exception {
        final Method registry = RestHighLevelClient.class.getDeclaredMethod("getDefaultNamedXContents");
        registry.setAccessible(true);
        @SuppressWarnings("unchecked")
        final List<NamedXContentRegistry.Entry> entries = (List<NamedXContentRegistry.Entry>) registry.invoke(null);
        try (XContentParser parser = XContentType.JSON.xContent().createParser(
                new NamedXContentRegistry(entries), DeprecationHandler.THROW_UNSUPPORTED_OPERATION, ES_RESPONSE)) {
            es = SearchResponse.fromXContent(parser);
        }
    }

    /** @return the first Elasticsearch bucket of aggregation {@code name} */
    private static Terms.Bucket esBucket(final String name) {
        return ((Terms) es.getAggregations().get(name)).getBuckets().get(0);
    }

    /** @return the neutral bucket built from the first Elasticsearch bucket of {@code name} (Phase 0 {@code search}) */
    private static AggregationBucket fromEs(final String name) {
        return ContentSearchResponse.from(es).aggregations().get(name).get(0);
    }

    /** @return the neutral bucket OpenSearch's date-field terms bucket becomes (Phase 3) */
    private static AggregationBucket osDate() {
        return AggregationBucket.fromOS(LongTermsBucket.of(
                b -> b.key(k -> k.signed(MOD_DATE)).keyAsString(MOD_DATE_TEXT).docCount(3L)));
    }

    /** @return the neutral bucket OpenSearch's long-field terms bucket becomes (Phase 3) */
    private static AggregationBucket osLang() {
        return AggregationBucket.fromOS(LongTermsBucket.of(b -> b.key(k -> k.signed(1L)).docCount(2L)));
    }

    /** Renders {@code vtl} with {@code $b} bound to {@code bucket}. */
    private static String render(final String vtl, final Object bucket) {
        return NeutralSearchFixtures.render(vtl, Map.of("b", bucket, "json", new JSONTool()));
    }

    /**
     * Method to test: {@link AggregationBucket#fromOS(LongTermsBucket)}, read through
     *          {@code $estool.search}.
     * Given Scenario: a terms bucket on a long field, from Elasticsearch and from OpenSearch.
     * ExpectedResult: OpenSearch's bucket prints the same key, key text and number as Elasticsearch's.
     */
    @Test
    public void testFromOS_WhenLongField_ShouldPrintTheKeyElasticsearchPrinted() {
        final String vtl = "$b.key|$b.keyAsString|$b.keyAsNumber";
        final String phase0 = render(vtl, fromEs("by_lang"));
        assertEquals("1|1|1", phase0);
        assertEquals(phase0, render(vtl, osLang()));
    }

    /**
     * Method to test: {@link AggregationBucket#fromOS(LongTermsBucket)}, read through
     *          {@code $estool.search}.
     * Given Scenario: a terms bucket on a date field, from Elasticsearch and from OpenSearch.
     * ExpectedResult: OpenSearch's bucket prints the same key, key text and number as Elasticsearch's.
     */
    @Test
    public void testFromOS_WhenDateField_ShouldPrintTheKeyElasticsearchPrinted() {
        final String vtl = "$b.key|$b.keyAsString|$!b.keyAsNumber";
        assertEquals(render(vtl, fromEs("by_date")), render(vtl, osDate()));
    }

    /**
     * Method to test: the {@code esSearch} legacy view of the bucket
     *          ({@link AggregationBucket#withLegacyKeyAsString()}), printed by {@code $json.generate}.
     * Given Scenario: a terms bucket on a date field. Before Phase 2, {@code esSearch} hands templates
     *          Elasticsearch's own bucket; from Phase 2 on it hands the legacy view of the neutral one.
     * ExpectedResult: {@code $json.generate($b).key}, {@code $b.key} and {@code $b.keyAsNumber} print the
     *          same epoch-millis in both.
     */
    @Test
    public void testLegacyView_WhenDateField_ShouldGenerateTheKeyElasticsearchGenerated() {
        final String vtl = "$json.generate($b).get(\"key\")|$b.key|$b.keyAsNumber";
        final String phase0 = render(vtl, esBucket("by_date"));
        assertEquals(MOD_DATE + "|" + MOD_DATE + "|" + MOD_DATE, phase0);
        assertEquals(phase0, render(vtl, osDate().withLegacyKeyAsString()));
    }

    /**
     * Method to test: {@link AggregationBucket#fromOS(LongTermsBucket)} on an {@code unsigned_long} value.
     * Given Scenario: OpenSearch returns a key that does not fit a Java long, so the union holds it as
     *          its unsigned String.
     * ExpectedResult: the key is that number, not the union's class name.
     */
    @Test
    public void testFromOS_WhenUnsignedValue_ShouldKeepTheNumber() {
        final AggregationBucket bucket = AggregationBucket.fromOS(
                LongTermsBucket.of(b -> b.key(k -> k.unsigned(MAX_UNSIGNED)).docCount(1L)));
        assertEquals(MAX_UNSIGNED, bucket.key());
        assertEquals(new java.math.BigInteger(MAX_UNSIGNED), bucket.getKeyAsNumber());
    }

    /**
     * Method to test: the {@code esSearch} legacy view of a bucket built from Elasticsearch, printed by
     *          {@code $json.generate}.
     * Given Scenario: a terms bucket on a double field (key {@code 1.5}), read through {@code esSearch}
     *          with the compatibility flag on before Phase 2, so the neutral bucket serves it.
     * ExpectedResult: it prints the same key as Elasticsearch's own bucket, instead of failing on a
     *          number that is not an integer.
     */
    @Test
    public void testLegacyView_WhenDoubleField_ShouldGenerateTheDecimalKey() {
        final String vtl = "$json.generate($b).get(\"key\")|$b.keyAsNumber";
        final String phase0 = render(vtl, esBucket("by_score"));
        assertEquals("1.5|1.5", phase0);
        assertEquals(phase0, render(vtl, fromEs("by_score").withLegacyKeyAsString()));
    }
}
