package com.dotcms.health.checks.cdi;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.dotcms.content.index.IndexAPI;
import com.dotcms.content.index.domain.SearchClusterHealth;
import com.dotcms.health.model.HealthCheckResult;
import com.dotcms.observability.ObservabilityFeature;
import com.dotmarketing.business.APILocator;
import java.util.Map;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

/**
 * Unit tests for the data {@link ElasticsearchHealthCheck} records, which the observability
 * portlet reads to show whether search can be reached and the cluster's state without asking the
 * search cluster again.
 */
public class ElasticsearchHealthCheckTest {

    private MockedStatic<APILocator> apiLocator;
    private IndexAPI indexAPI;

    @Before
    public void setUp() {
        indexAPI = mock(IndexAPI.class);
        apiLocator = mockStatic(APILocator.class);
        apiLocator.when(APILocator::getESIndexAPI).thenReturn(indexAPI);
        ObservabilityFeature.setEnabledForTesting(true);
    }

    @After
    public void tearDown() {
        apiLocator.close();
        ObservabilityFeature.setEnabledForTesting(null);
    }

    /**
     * Method to test: {@link ElasticsearchHealthCheck#check()}
     * Given Scenario: the Observability feature is off, which is the default, and the search
     * cluster answers green.
     * Expected Result: the data has only the keys it had before the feature, with no
     * {@code clusterStatus}, {@code engine} or {@code timedOut}.
     */
    @Test
    public void testFeatureOffAddsNoKeys() {
        ObservabilityFeature.setEnabledForTesting(false);
        final SearchClusterHealth green = health("green", SearchClusterHealth.Engine.OPENSEARCH, false);
        when(indexAPI.getClusterHealthSummary()).thenReturn(green);

        final Map<String, Object> data = data(new ElasticsearchHealthCheck().check());

        assertFalse(data.containsKey("clusterStatus"));
        assertFalse(data.containsKey("engine"));
        assertFalse(data.containsKey("timedOut"));
        assertEquals(Boolean.TRUE, data.get("apiAvailable"));
    }

    /**
     * Method to test: {@link ElasticsearchHealthCheck#check()}
     * Given Scenario: the search cluster answers green from OpenSearch.
     * Expected Result: the data carries {@code clusterStatus=GREEN}, {@code engine=OPENSEARCH} and
     * {@code timedOut=false}, next to the keys it already had.
     */
    @Test
    public void testDataCarriesClusterStatusEngineAndTimedOut() {
        final SearchClusterHealth green = health("green", SearchClusterHealth.Engine.OPENSEARCH, false);
        when(indexAPI.getClusterHealthSummary()).thenReturn(green);

        final Map<String, Object> data = data(new ElasticsearchHealthCheck().check());

        assertEquals("GREEN", data.get("clusterStatus"));
        assertEquals("OPENSEARCH", data.get("engine"));
        assertEquals(Boolean.FALSE, data.get("timedOut"));
        assertEquals(Boolean.TRUE, data.get("apiAvailable"));
    }

    /**
     * Method to test: {@link ElasticsearchHealthCheck#check()}
     * Given Scenario: the cluster's health request timed out on the server, reporting red from
     * Elasticsearch.
     * Expected Result: the check still records the state it was given and says it timed out.
     */
    @Test
    public void testTimedOutAnswerIsRecorded() {
        final SearchClusterHealth red = health("red", SearchClusterHealth.Engine.ELASTICSEARCH, true);
        when(indexAPI.getClusterHealthSummary()).thenReturn(red);

        final Map<String, Object> data = data(new ElasticsearchHealthCheck().check());

        assertEquals("RED", data.get("clusterStatus"));
        assertEquals("ELASTICSEARCH", data.get("engine"));
        assertEquals(Boolean.TRUE, data.get("timedOut"));
        assertEquals(Boolean.FALSE, data.get("apiAvailable"));
    }

    /**
     * Method to test: {@link ElasticsearchHealthCheck#check()}
     * Given Scenario: the search cluster cannot be reached at all.
     * Expected Result: no cluster state or engine is invented; the data only says the API is not
     * available.
     */
    @Test
    public void testUnreachableClusterHasNoState() {
        when(indexAPI.getClusterHealthSummary()).thenThrow(new IllegalStateException("connection refused"));

        final Map<String, Object> data = data(new ElasticsearchHealthCheck().check());

        assertFalse(data.containsKey("clusterStatus"));
        assertFalse(data.containsKey("engine"));
        assertEquals(Boolean.FALSE, data.get("apiAvailable"));
    }

    /** Builds a cluster health summary with the given status, engine and time-out flag. */
    private static SearchClusterHealth health(final String status, final SearchClusterHealth.Engine engine,
            final boolean timedOut) {
        final SearchClusterHealth health = mock(SearchClusterHealth.class);
        when(health.status()).thenReturn(status);
        when(health.engine()).thenReturn(engine);
        when(health.timedOut()).thenReturn(timedOut);
        return health;
    }

    /** Returns the result's structured data, failing if there is none. */
    private static Map<String, Object> data(final HealthCheckResult result) {
        assertTrue("the check should record structured data", result.data().isPresent());
        return result.data().get();
    }
}
