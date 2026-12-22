package com.dotcms.enterprise.publishing.sitesearch;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.junit.Test;

/**
 * Pure unit tests for {@link OSSiteSearchAPI#closedSiteSearchIndices(java.util.Collection)}, the
 * step of {@link OSSiteSearchAPI#listClosedIndices()} that keeps the Site Search indices of the
 * closed indices OpenSearch returns. No live cluster is needed: the helper is a static function of
 * the closed index names without the cluster prefix (issue #39006).
 */
public class OSSiteSearchClosedIndicesTest {

    /**
     * Given : the closed indices of an install, Site Search and content ones, as OpenSearch names
     *         them ({@code .os}-tagged)
     * When  : the Site Search ones are kept
     * Then  : only the Site Search indices are returned, by logical name, newest first
     */
    @Test
    public void keepsSiteSearchIndices_byLogicalName_newestFirst() {
        final List<String> closed = List.of(
                "sitesearch_20260101000000.os",
                "working_20260101000000.os",
                "sitesearch_20260102000000.os",
                "live_20260101000000.os");

        assertEquals(List.of("sitesearch_20260102000000", "sitesearch_20260101000000"),
                OSSiteSearchAPI.closedSiteSearchIndices(closed));
    }

    /**
     * Given : only closed content indices, which is what {@code IndexAPI.getClosedIndexes()} lists
     * When  : the Site Search ones are kept
     * Then  : the result is empty
     */
    @Test
    public void contentIndicesOnly_yieldNoSiteSearchIndex() {
        assertTrue(OSSiteSearchAPI.closedSiteSearchIndices(
                List.of("working_20260101000000.os", "live_20260101000000.os")).isEmpty());
    }

    /**
     * Given : the same Site Search index with and without the {@code .os} tag, as in a cluster ES
     *         and OpenSearch share in tests
     * When  : the Site Search ones are kept
     * Then  : it is returned once
     */
    @Test
    public void taggedAndUntaggedName_listedOnce() {
        assertEquals(List.of("sitesearch_20260101000000"),
                OSSiteSearchAPI.closedSiteSearchIndices(
                        List.of("sitesearch_20260101000000.os", "sitesearch_20260101000000")));
    }
}
