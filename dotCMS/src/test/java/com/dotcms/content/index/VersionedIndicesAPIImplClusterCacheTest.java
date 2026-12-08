package com.dotcms.content.index;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.dotmarketing.business.DotCacheAdministrator;
import com.dotmarketing.db.HibernateUtil;
import java.util.ArrayList;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

/**
 * Every dotCMS node keeps the OpenSearch index pointers in its own cache. When one node changes
 * them (a full reindex starting, a switchover, an index activated by hand) the other nodes must
 * drop their copy, or they keep writing to and reading from the indices they had before
 * (issue #38916).
 *
 * <p>Only a cache {@code remove} reaches the other nodes: a {@code put} updates the local copy
 * alone. These tests pin that saving the pointers drops this node's copy at once, removes the
 * cached copy on every node once the transaction commits, and only drops this node's copy again
 * if the transaction rolls back.</p>
 */
public class VersionedIndicesAPIImplClusterCacheTest {

    // The cache administrator stores keys and groups lowercased (put/get/remove fold the case),
    // but removeLocalOnly passes them through as given: a local drop only hits the stored entry
    // when the caller lowercases them first.
    private static final String GROUP = "versionedindicescache";
    private static final String VERSION_KEY = "version:3.x";
    private static final String ALL_VERSIONS_KEY = "all_versions";

    private IndicesFactory indicesFactory;
    private DotCacheAdministrator cacheAdmin;
    private VersionedIndicesAPIImpl api;

    private MockedStatic<HibernateUtil> hibernate;
    private final List<Runnable> onCommit = new ArrayList<>();
    private final List<Runnable> onRollback = new ArrayList<>();

    @Before
    public void setUp() {
        indicesFactory = mock(IndicesFactory.class);
        cacheAdmin = mock(DotCacheAdministrator.class);
        api = new VersionedIndicesAPIImpl(indicesFactory, cacheAdmin);

        // saveIndices always runs in a transaction: capture the listeners instead of running them.
        hibernate = mockStatic(HibernateUtil.class);
        hibernate.when(() -> HibernateUtil.addSyncCommitListener(any(Runnable.class)))
                .thenAnswer(inv -> onCommit.add(inv.getArgument(0)));
        hibernate.when(() -> HibernateUtil.addRollbackListener(any(Runnable.class)))
                .thenAnswer(inv -> onRollback.add(inv.getArgument(0)));
    }

    @After
    public void tearDown() {
        hibernate.close();
    }

    private static VersionedIndices reindexStarted() {
        return VersionedIndicesImpl.builder()
                .version(VersionedIndices.OPENSEARCH_3X)
                .working("cluster_x.working_20261203154712.os")
                .live("cluster_x.live_20261203154712.os")
                .reindexWorking("cluster_x.working_20261207231903.os")
                .reindexLive("cluster_x.live_20261207231903.os")
                .build();
    }

    /**
     * Before the commit, this node has already dropped its own copy (so its next read goes to the
     * database) but nothing has been sent to the other nodes, and the saved pointers were never
     * put in the cache.
     */
    @Test
    public void saveIndices_dropsOnlyTheLocalCopyBeforeCommit() throws Exception {
        api.saveIndices(reindexStarted());

        verify(cacheAdmin).removeLocalOnly(VERSION_KEY, GROUP, false);
        verify(cacheAdmin).removeLocalOnly(ALL_VERSIONS_KEY, GROUP, false);
        verify(cacheAdmin, never()).remove(anyString(), anyString());
        verify(cacheAdmin, never()).put(argThat(VERSION_KEY::equalsIgnoreCase), any(), anyString());
    }

    /**
     * Once the transaction commits, the cached pointers are removed through the call every node
     * hears about, for both the version entry and the list of all versions.
     */
    @Test
    public void saveIndices_removesTheCachedPointersOnEveryNodeAfterCommit() throws Exception {
        api.saveIndices(reindexStarted());
        assertEquals("one removal must be registered to run on commit", 1, onCommit.size());

        onCommit.forEach(Runnable::run);

        // remove() folds the case itself, so it may receive the arguments in any case.
        verify(cacheAdmin).remove(argThat(VERSION_KEY::equalsIgnoreCase), argThat(GROUP::equalsIgnoreCase));
        verify(cacheAdmin).remove(argThat(ALL_VERSIONS_KEY::equalsIgnoreCase), argThat(GROUP::equalsIgnoreCase));
    }

    /**
     * If the transaction rolls back, nothing is sent to the other nodes (their copy is still
     * right), and this node drops its copy again in case a read cached the uncommitted row.
     */
    @Test
    public void saveIndices_onRollbackDropsOnlyTheLocalCopyAgain() throws Exception {
        api.saveIndices(reindexStarted());
        assertEquals("one local drop must be registered to run on rollback", 1, onRollback.size());

        onRollback.forEach(Runnable::run);

        verify(cacheAdmin, times(2)).removeLocalOnly(VERSION_KEY, GROUP, false);
        verify(cacheAdmin, times(2)).removeLocalOnly(ALL_VERSIONS_KEY, GROUP, false);
        verify(cacheAdmin, never()).remove(anyString(), anyString());
    }
}
