package com.dotcms.content.index.opensearch;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * How {@link OSSearchAPIImpl} lowercases a query before running it: {@code $estool.search},
 * {@code $estool.raw} and {@code /api/es/raw} all go through it on OpenSearch (#39024).
 */
public class OSSearchAPIImplQueryNormalizationTest {

    /**
     * Method to test: {@link OSSearchAPIImpl#normalizeQuery(String)}
     * Given Scenario: a query with a mixed-case field name, a Lucene operator and a
     *          {@code date_histogram} whose {@code format} is {@code yyyy-MM}.
     * ExpectedResult: field names and values are lowercased as before, the operator is kept, and the
     *          format stays {@code yyyy-MM}, so the buckets print {@code 2024-01} and not {@code 2024-00}
     *          (minutes).
     */
    @Test
    public void testNormalizeQuery_WhenDateHistogramFormat_ShouldKeepItsCase() {
        final String query = "{\"query\":{\"query_string\":{\"query\":\"+contentType:(Blog OR News)\"}},"
                + "\"aggs\":{\"by_month\":{\"date_histogram\":{\"field\":\"modDate\","
                + "\"calendar_interval\":\"month\",\"format\":\"yyyy-MM\"}}}}";

        assertEquals("{\"query\":{\"query_string\":{\"query\":\"+contenttype:(blog OR news)\"}},"
                + "\"aggs\":{\"by_month\":{\"date_histogram\":{\"field\":\"moddate\","
                + "\"calendar_interval\":\"month\",\"format\":\"yyyy-MM\"}}}}",
                OSSearchAPIImpl.normalizeQuery(query));
    }
}
