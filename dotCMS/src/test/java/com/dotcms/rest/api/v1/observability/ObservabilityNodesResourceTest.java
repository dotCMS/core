package com.dotcms.rest.api.v1.observability;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.dotcms.observability.NodeIdentity;
import com.dotcms.observability.ObservabilityFeature;
import com.dotcms.observability.audit.ObservabilityAuditService;
import com.dotcms.observability.cluster.NodeAnswer;
import com.dotcms.observability.cluster.NodeQueryClient;
import com.dotcms.observability.cluster.NodeReply;
import com.dotcms.observability.health.ObservabilityHealthService;
import com.dotcms.observability.metrics.MetricsCollection;
import com.dotcms.observability.metrics.NodeMetrics;
import com.dotcms.observability.metrics.ObservabilityMetricsService;
import com.dotcms.rest.ErrorEntity;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.ResponseEntityView;
import com.dotcms.rest.WebResource;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.User;
import java.util.List;
import java.util.Optional;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.ws.rs.NotFoundException;
import javax.ws.rs.core.Response;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

/**
 * Tests the node picker endpoints of {@link ObservabilityResource}: the list of running nodes, and the health and
 * metrics of any one of them, asked through the every-node mechanism. A node that does not answer is reported as not
 * answering, never as missing (User Story 7).
 */
public class ObservabilityNodesResourceTest {

    private final HttpServletRequest request = mock(HttpServletRequest.class);
    private final HttpServletResponse response = mock(HttpServletResponse.class);
    private final WebResource webResource = mock(WebResource.class);
    private final NodeQueryClient client = mock(NodeQueryClient.class);
    private final ObservabilityMetricsService metricsService = mock(ObservabilityMetricsService.class);
    private MockedStatic<LanguageUtil> languageUtil;
    private ObservabilityResource resource;

    @Before
    public void setUp() {
        ObservabilityFeature.setEnabledForTesting(true);
        // Every message lookup answers with its key.
        languageUtil = mockStatic(LanguageUtil.class, i -> i.getArguments().length > 1 ? i.getArgument(1) : null);
        final InitDataObject init = mock(InitDataObject.class);
        final User admin = mock(User.class);
        when(admin.getUserId()).thenReturn("dotcms.org.1");
        when(init.getUser()).thenReturn(admin);
        when(webResource.init(any(WebResource.InitBuilder.class))).thenReturn(init);
        final NodeIdentity identity = mock(NodeIdentity.class);
        when(identity.serverId()).thenReturn("a");
        when(identity.name()).thenReturn("node-1");
        when(metricsService.read()).thenReturn(new NodeMetrics(MetricsCollection.ENABLED, false, List.of()));
        resource = new ObservabilityResource(webResource, mock(ObservabilityHealthService.class), metricsService,
                mock(ObservabilityAuditService.class), identity, client);
    }

    @After
    public void tearDown() {
        languageUtil.close();
        ObservabilityFeature.setEnabledForTesting(null);
    }

    /**
     * Given: two running nodes.
     * When:  the node list is read.
     * Then:  both are listed, this node marked, without asking any node anything.
     */
    @Test
    public void getNodes_listsTheRunningNodes() {
        when(client.nodes()).thenReturn(List.of(new NodeQueryClient.Node("a", "node-1", true),
                new NodeQueryClient.Node("b", "node-2", false)));

        final NodesView view = resource.getNodes(request, response).getEntity();

        assertEquals(List.of(new NodeOptionView("a", "node-1", true), new NodeOptionView("b", "node-2", false)),
                view.nodes());
    }

    /**
     * Given: another node answers the metrics query.
     * When:  its metrics are read.
     * Then:  its answer is the entity, as that node built it.
     */
    @Test
    public void getNodeMetrics_returnsTheOtherNodesAnswer() {
        final ObjectNode body = JsonNodeFactory.instance.objectNode().put("from", "node-2");
        when(client.askOne(eq("b"), eq("metrics"), anyMap(), eq("dotcms.org.1"), any()))
                .thenReturn(Optional.of(new NodeReply("b", "node-2", false, NodeAnswer.ANSWERED, body)));

        final Response answer = resource.getNodeMetrics(request, response, "b");

        assertEquals(200, answer.getStatus());
        assertSame(body, ((ResponseEntityView<?>) answer.getEntity()).getEntity());
    }

    /**
     * Given: this node's own id.
     * When:  its metrics or health are read through the picker.
     * Then:  this node answers in-process, as the plain endpoints do.
     */
    @Test
    public void getNodeMetrics_answersThisNodeInProcess() {
        when(client.askOne(eq("a"), eq("metrics"), anyMap(), anyString(), any())).thenAnswer(i -> Optional.of(
                new NodeReply("a", "node-1", true, NodeAnswer.ANSWERED,
                        ((java.util.function.Supplier<?>) i.getArgument(4)).get())));

        final Response answer = resource.getNodeMetrics(request, response, "a");

        assertEquals(200, answer.getStatus());
        final MetricsView view = (MetricsView) ((ResponseEntityView<?>) answer.getEntity()).getEntity();
        assertEquals("node-1", view.node().name());
    }

    /**
     * Given: a node that does not answer in time, one that fails, and an id that is not running.
     * When:  their health is read.
     * Then:  504 NODE_NOT_ANSWERING, 502 NODE_FAILED and 404 UNKNOWN_NODE.
     */
    @Test
    public void getNodeHealth_reportsANodeThatDidNotAnswer() {
        when(client.askOne(eq("slow"), eq("health"), anyMap(), anyString(), any()))
                .thenReturn(Optional.of(new NodeReply("slow", "node-3", false, NodeAnswer.NOT_ANSWERING, null)));
        when(client.askOne(eq("bad"), eq("health"), anyMap(), anyString(), any()))
                .thenReturn(Optional.of(new NodeReply("bad", "node-4", false, NodeAnswer.FAILED, null)));
        when(client.askOne(eq("gone"), eq("health"), anyMap(), anyString(), any())).thenReturn(Optional.empty());

        assertError(resource.getNodeHealth(request, response, "slow"), 504, "NODE_NOT_ANSWERING");
        assertError(resource.getNodeHealth(request, response, "bad"), 502, "NODE_FAILED");
        assertError(resource.getNodeHealth(request, response, "gone"), 404, "UNKNOWN_NODE");
    }

    /**
     * Given: the feature is off.
     * When:  any node picker endpoint is called.
     * Then:  404 before the caller is looked at, and no node is asked.
     */
    @Test
    public void everyNodeEndpoint_answersNotFoundWhenOff() {
        ObservabilityFeature.setEnabledForTesting(false);

        assertThrows(NotFoundException.class, () -> resource.getNodes(request, response));
        assertThrows(NotFoundException.class, () -> resource.getNodeHealth(request, response, "b"));
        assertThrows(NotFoundException.class, () -> resource.getNodeMetrics(request, response, "b"));
        verifyNoInteractions(webResource, client);
    }

    private static void assertError(final Response answer, final int status, final String code) {
        assertEquals(status, answer.getStatus());
        final List<ErrorEntity> errors = ((ResponseEntityView<?>) answer.getEntity()).getErrors();
        assertEquals(code, errors.get(0).getErrorCode());
        assertTrue(errors.size() == 1);
    }
}
