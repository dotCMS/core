package com.dotcms.content.elasticsearch.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.content.elasticsearch.business.ContentletIndexAPI;
import com.dotcms.content.elasticsearch.business.IndiciesAPI;
import com.dotcms.content.elasticsearch.business.IndiciesInfo;
import com.dotcms.content.index.IndexAPI;
import com.dotmarketing.business.APILocator;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/**
 * Tests the index names the reindex status reports ({@code currentIndexPath} and
 * {@code newIndexPath}), which {@code GET /api/v1/esindex/reindex} and the Maintenance portlet
 * show while a full reindex runs.
 *
 * <p>The names must come from the same phase-aware source as the index list
 * ({@link ContentletIndexAPI#getCurrentIndex()} / {@link ContentletIndexAPI#getNewIndex()}). Up
 * to now they were read from the legacy Elasticsearch store, so in migration phase 3 they showed
 * the old ES indices and no index being built (#38999).</p>
 *
 * <p>The legacy store is stubbed with names different from the phase-aware ones, so a test only
 * passes when the status reads the phase-aware source.</p>
 */
class ESReindexationProcessStatusTest {

    private static final IndiciesInfo LEGACY_ES_POINTERS = new IndiciesInfo.Builder()
            .setWorking("working_20240101000000")
            .setLive("live_20240101000000")
            .build();

    /**
     * Given a reindex in phase 3, the current index path is the active OpenSearch pair that
     * {@link ContentletIndexAPI#getCurrentIndex()} reports, not the legacy ES pointers.
     */
    @Test
    void testCurrentIndexPath_WhenPhase3_ShouldReportTheActiveOpenSearchPair() throws Exception {
        final ContentletIndexAPI contentletIndexAPI = mock(ContentletIndexAPI.class);
        when(contentletIndexAPI.getCurrentIndex())
                .thenReturn(List.of("working_20240102000000.os", "live_20240102000000.os"));

        try (MockedStatic<APILocator> api = stubLocator(contentletIndexAPI)) {

            assertEquals("[working_20240102000000.os,live_20240102000000.os]",
                    ESReindexationProcessStatus.currentIndexPath());
        }
    }

    /**
     * Given a reindex in phase 3, the new index path is the OpenSearch pair being built that
     * {@link ContentletIndexAPI#getNewIndex()} reports, instead of the empty {@code "[,]"} the
     * legacy store gives.
     */
    @Test
    void testGetNewIndexPath_WhenPhase3_ShouldReportTheOpenSearchPairBeingBuilt() throws Exception {
        final ContentletIndexAPI contentletIndexAPI = mock(ContentletIndexAPI.class);
        when(contentletIndexAPI.getNewIndex())
                .thenReturn(List.of("working_20240103000000.os", "live_20240103000000.os"));

        try (MockedStatic<APILocator> api = stubLocator(contentletIndexAPI)) {

            assertEquals("[working_20240103000000.os,live_20240103000000.os]",
                    ESReindexationProcessStatus.getNewIndexPath());
        }
    }

    /**
     * Given no index being built, the new index path keeps the {@code "[,]"} the endpoint
     * always answered in that case, so phases 0-2 output does not change.
     */
    @Test
    void testGetNewIndexPath_WhenNothingIsBeingBuilt_ShouldKeepTheEmptyPair() throws Exception {
        final ContentletIndexAPI contentletIndexAPI = mock(ContentletIndexAPI.class);
        when(contentletIndexAPI.getNewIndex()).thenReturn(List.of());

        try (MockedStatic<APILocator> api = stubLocator(contentletIndexAPI)) {

            assertEquals("[,]", ESReindexationProcessStatus.getNewIndexPath());
        }
    }

    /**
     * Given only a live index is set, it is reported in the live slot. The index API skips unset
     * indices, so reading the list by position would show the live index as the working one.
     */
    @Test
    void testCurrentIndexPath_WhenOnlyLiveIsSet_ShouldKeepItInTheLiveSlot() throws Exception {
        final ContentletIndexAPI contentletIndexAPI = mock(ContentletIndexAPI.class);
        when(contentletIndexAPI.getCurrentIndex()).thenReturn(List.of("live_20240104000000.os"));

        try (MockedStatic<APILocator> api = stubLocator(contentletIndexAPI)) {

            assertEquals("[,live_20240104000000.os]",
                    ESReindexationProcessStatus.currentIndexPath());
        }
    }

    /**
     * Stubs {@link APILocator}: the phase-aware API answers what each test sets, and the legacy
     * ES store answers {@link #LEGACY_ES_POINTERS}, which no test expects.
     */
    private static MockedStatic<APILocator> stubLocator(final ContentletIndexAPI contentletIndexAPI)
            throws Exception {
        final IndiciesAPI indiciesAPI = mock(IndiciesAPI.class);
        when(indiciesAPI.loadIndicies()).thenReturn(LEGACY_ES_POINTERS);

        final IndexAPI indexAPI = mock(IndexAPI.class);
        // Mirrors IndexAPI.removeClusterIdFromName: no cluster prefix here, and null becomes "".
        when(indexAPI.removeClusterIdFromName(any())).thenAnswer(call -> {
            final String name = call.getArgument(0);
            return name == null ? "" : name;
        });

        final MockedStatic<APILocator> api = Mockito.mockStatic(APILocator.class);
        api.when(APILocator::getContentletIndexAPI).thenReturn(contentletIndexAPI);
        api.when(APILocator::getIndiciesAPI).thenReturn(indiciesAPI);
        api.when(APILocator::getESIndexAPI).thenReturn(indexAPI);
        return api;
    }
}
