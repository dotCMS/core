package com.dotcms.cdn.workflow;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.cdn.api.DotCDNAPI;
import com.dotcms.concurrent.DotConcurrentException;
import com.dotcms.concurrent.DotConcurrentFactory;
import com.dotcms.concurrent.DotSubmitter;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.db.HibernateUtil;
import com.dotmarketing.portlets.contentlet.business.HostAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.workflows.model.WorkflowActionClassParameter;
import com.dotmarketing.portlets.workflows.model.WorkflowProcessor;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/**
 * Unit tests for {@link DotCDNInvalidateActionlet}. The action runs inside the workflow's
 * transaction, so the purge must wait for the commit: a purge sent earlier lets the CDN fetch the
 * old content again and cache it. The commit listener and the background executor are replaced
 * here by lists the test runs by hand, so each step can be checked on its own.
 */
class DotCDNInvalidateActionletTest {

    private MockedStatic<HibernateUtil> hibernateUtil;
    private MockedStatic<APILocator> apiLocator;
    private MockedStatic<DotCDNAPI> dotCdnApi;
    private MockedStatic<DotConcurrentFactory> concurrentFactory;

    private final DotSubmitter submitter = mock(DotSubmitter.class);
    private final List<Runnable> commitListeners = new ArrayList<>();
    private final List<Runnable> submittedTasks = new ArrayList<>();
    private final DotCDNAPI cdnApi = mock(DotCDNAPI.class);
    private final Contentlet contentlet = mock(Contentlet.class);

    @BeforeEach
    void setUp() throws Exception {
        hibernateUtil = mockStatic(HibernateUtil.class);
        hibernateUtil.when(() -> HibernateUtil.addCommitListenerNoThrow(any(Runnable.class)))
                .thenAnswer(invocation -> commitListeners.add(invocation.getArgument(0)));

        final Host host = mock(Host.class);
        final HostAPI hostAPI = mock(HostAPI.class);
        when(hostAPI.find(anyString(), any(), anyBoolean())).thenReturn(host);
        apiLocator = mockStatic(APILocator.class);
        apiLocator.when(APILocator::getHostAPI).thenReturn(hostAPI);

        dotCdnApi = mockStatic(DotCDNAPI.class);
        dotCdnApi.when(() -> DotCDNAPI.isConfigured(host)).thenReturn(true);
        dotCdnApi.when(() -> DotCDNAPI.api(host)).thenReturn(cdnApi);

        doAnswer(invocation -> {
            submittedTasks.add(invocation.getArgument(0));
            return null;
        }).when(submitter).submit(any(Runnable.class));
        final DotConcurrentFactory factory = mock(DotConcurrentFactory.class);
        when(factory.getSubmitter()).thenReturn(submitter);
        concurrentFactory = mockStatic(DotConcurrentFactory.class);
        concurrentFactory.when(DotConcurrentFactory::getInstance).thenReturn(factory);

        when(contentlet.getHost()).thenReturn("site-id");
        when(contentlet.getIdentifier()).thenReturn("content-id");
    }

    @AfterEach
    void tearDown() {
        concurrentFactory.close();
        dotCdnApi.close();
        apiLocator.close();
        hibernateUtil.close();
    }

    @Test
    void executeAction_purgeContentlet_purgesOnlyAfterTheCommit() {
        execute("true");

        verify(cdnApi, never()).invalidateContentlet(any(), anyList());
        assertEquals(List.of(), submittedTasks, "nothing may be sent before the commit");

        runCommitListenersAndTasks();

        verify(cdnApi).invalidateContentlet(contentlet, List.of("/extra"));
    }

    @Test
    void executeAction_relatedPagesOnly_purgesOnlyAfterTheCommit() {
        execute("false");

        verify(cdnApi, never()).invalidateRelatedPages(any(), anyList());
        assertEquals(List.of(), submittedTasks, "nothing may be sent before the commit");

        runCommitListenersAndTasks();

        verify(cdnApi).invalidateRelatedPages(contentlet, List.of("/extra"));
    }

    /**
     * The purge is a remote call, so after the commit it is handed to the background executor
     * rather than run on the thread that committed the workflow action.
     */
    @Test
    void executeAction_atCommit_handsThePurgeToTheBackgroundExecutor() {
        execute("true");

        commitListeners.forEach(Runnable::run);

        verify(cdnApi, never()).invalidateContentlet(any(), anyList());
        assertEquals(1, submittedTasks.size());
    }

    /** A full executor must not fail an already committed workflow. */
    @Test
    void toleratesRejectedSubmission() {
        org.mockito.Mockito.doThrow(new DotConcurrentException("queue full"))
                .when(submitter).submit(any(Runnable.class));
        execute("true");

        assertDoesNotThrow(this::runCommitListenersAndTasks);
        verify(submitter).submit(any(Runnable.class));
    }

    @Test
    void executeAction_purgeFails_doesNotThrow() {
        when(cdnApi.invalidateContentlet(any(), anyList()))
                .thenThrow(new IllegalStateException("CDN unreachable"));

        execute("true");

        assertDoesNotThrow(this::runCommitListenersAndTasks);
    }

    /**
     * Block on Failure must report the purge result before the workflow continues, so it purges
     * at once, inside the transaction, rather than after the commit.
     */
    @Test
    void executeAction_blockOnFailure_purgesBeforeReturning() {
        when(cdnApi.invalidateContentlet(any(), anyList())).thenReturn(true);

        execute("true", "true");

        verify(cdnApi).invalidateContentlet(contentlet, List.of("/extra"));
        assertEquals(List.of(), commitListeners);
    }

    private void execute(final String purgeContentlet) {
        execute(purgeContentlet, "false");
    }

    private void execute(final String purgeContentlet, final String blockOnFailure) {
        final WorkflowProcessor processor = mock(WorkflowProcessor.class);
        when(processor.getContentlet()).thenReturn(contentlet);
        new DotCDNInvalidateActionlet().executeAction(processor, Map.of(
                "purgeContentlet", parameter(purgeContentlet),
                "purgeUrl", parameter("/extra"),
                "blockOnFailure", parameter(blockOnFailure)));
    }

    private void runCommitListenersAndTasks() {
        commitListeners.forEach(Runnable::run);
        submittedTasks.forEach(Runnable::run);
    }

    private static WorkflowActionClassParameter parameter(final String value) {
        final WorkflowActionClassParameter parameter = new WorkflowActionClassParameter();
        parameter.setValue(value);
        return parameter;
    }
}
