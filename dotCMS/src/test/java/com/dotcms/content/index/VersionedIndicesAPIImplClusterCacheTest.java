package com.dotcms.content.index;

import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.dotmarketing.business.DotCacheAdministrator;
import com.dotmarketing.db.HibernateUtil;
import java.util.ArrayList;
import java.util.List;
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
 * alone. These tests pin that saving the pointers removes the cached copy, and that the removal
 * waits for the transaction to commit, so no node can reload the old row in between.</p>
 */
public class VersionedIndicesAPIImplClusterCacheTest {

    private static final String GROUP = "VersionedIndicesCache";
    private static final String VERSION_KEY = "version:" + VersionedIndices.OPENSEARCH_3X;

    private IndicesFactory indicesFactory;
    private DotCacheAdministrator cacheAdmin;
    private VersionedIndicesAPIImpl api;

    @Before
    public void setUp() {
        indicesFactory = mock(IndicesFactory.class);
        cacheAdmin = mock(DotCacheAdministrator.class);
        api = new VersionedIndicesAPIImpl(indicesFactory, cacheAdmin);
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
     * Saving the pointers removes the cached copy (which every node hears about) instead of
     * overwriting it locally (which only this node sees).
     */
    @Test
    public void saveIndices_removesTheCachedPointersOnEveryNode() throws Exception {
        try (MockedStatic<HibernateUtil> hibernate = mockStatic(HibernateUtil.class)) {
            // Outside a transaction a commit listener runs at once.
            hibernate.when(() -> HibernateUtil.addSyncCommitListener(any(Runnable.class)))
                    .thenAnswer(inv -> {
                        inv.<Runnable>getArgument(0).run();
                        return null;
                    });

            api.saveIndices(reindexStarted());

            verify(cacheAdmin).remove(VERSION_KEY, GROUP);
            verify(cacheAdmin, never()).put(eq(VERSION_KEY), any(), anyString());
        }
    }

    /**
     * The removal waits for the commit: a node that reloaded the pointers before it would cache
     * the old row again and keep it.
     */
    @Test
    public void saveIndices_removesTheCachedPointersOnlyAfterCommit() throws Exception {
        final List<Runnable> onCommit = new ArrayList<>();
        try (MockedStatic<HibernateUtil> hibernate = mockStatic(HibernateUtil.class)) {
            hibernate.when(() -> HibernateUtil.addSyncCommitListener(any(Runnable.class)))
                    .thenAnswer(inv -> {
                        onCommit.add(inv.getArgument(0));
                        return null;
                    });

            api.saveIndices(reindexStarted());

            verify(cacheAdmin, never()).remove(VERSION_KEY, GROUP);
            assertTrue("the removal must be registered to run on commit", !onCommit.isEmpty());

            onCommit.forEach(Runnable::run);
            verify(cacheAdmin).remove(VERSION_KEY, GROUP);
        }
    }
}
