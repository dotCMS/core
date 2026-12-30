package com.dotcms.content.elasticsearch.util;

import java.io.Serializable;
import java.util.Hashtable;
import java.util.List;
import java.util.Map;

import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.content.elasticsearch.business.ContentletIndexAPI;
import com.dotcms.content.elasticsearch.business.IndexType;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;

public class ESReindexationProcessStatus implements Serializable {

    /**
     * Tells whether a full reindex is running.
     *
     * @return {@code true} while a full reindex is in progress
     * @throws DotDataException if the index state cannot be read
     */
    public synchronized static boolean inFullReindexation() throws DotDataException {
        return indexAPI().isInFullReindex();
    }

    /**
     * The contentlet index API, looked up on every call rather than built once in a static field:
     * building {@code ContentletIndexAPIImpl} when this class loads pulled in the whole index
     * stack, and a second instance next to the one {@link APILocator} hands out.
     */
    private static ContentletIndexAPI indexAPI() {
        return APILocator.getContentletIndexAPI();
    }

    @CloseDBIfOpened
    public synchronized static int getContentCountToIndex() throws DotDataException {

        DotConnect dc = new DotConnect();
        dc.setSQL("select count(*) as cc from contentlet_version_info");
        return Integer.parseInt(dc.loadObjectResults().get(0).get("cc").toString());
    }

    @CloseDBIfOpened
    public static int getLastIndexationProgress() throws DotDataException {
        return getLastIndexationProgress(getContentCountToIndex());
    }

    @CloseDBIfOpened
    public static int getLastIndexationProgress(int countToIndex) throws DotDataException {
        long left = APILocator.getReindexQueueAPI().recordsInQueue();
        int x = (int) (countToIndex - left);

        return (x < 0) ? 0 : x;
    }

    /**
     * The active working and live content indices, as {@code [working,live]}.
     *
     * <p>Read from {@link ContentletIndexAPI#getCurrentIndex()}, the same phase-aware source the
     * index list uses: the Elasticsearch pointers in migration phases 0-2 and the OpenSearch ones
     * in phase 3. It used to read the legacy Elasticsearch store in every phase, so in phase 3 it
     * named indices that were no longer active (#38999).</p>
     *
     * @return the active pair, with an empty slot for an index that is not set
     * @throws DotDataException if the index pointers cannot be read
     */
    @CloseDBIfOpened
    public static String currentIndexPath() throws DotDataException {
        return indexPair(indexAPI().getCurrentIndex());
    }

    /**
     * The working and live content indices a full reindex is building, as {@code [working,live]},
     * or {@code [,]} when none is being built.
     *
     * <p>Read from {@link ContentletIndexAPI#getNewIndex()}, phase-aware like
     * {@link #currentIndexPath()}; in phase 3 it used to answer {@code [,]} while the reindex was
     * building a new OpenSearch pair (#38999).</p>
     *
     * @return the pair being built, with an empty slot for an index that is not set
     * @throws DotDataException if the index pointers cannot be read
     */
    @CloseDBIfOpened
    public static String getNewIndexPath() throws DotDataException {
        return indexPair(indexAPI().getNewIndex());
    }

    /**
     * Formats a working/live pair the way this status always has: {@code [working,live]}, with an
     * empty string for each index the list does not hold.
     *
     * <p>Each name is placed by its prefix, not by its position: the index API skips unset
     * indices, so a lone live index would otherwise land in the working slot.</p>
     *
     * @param names the working and live index names the index API lists; either may be missing
     * @return the pair in {@code [working,live]} form
     */
    private static String indexPair(final List<String> names) {
        final String working = names.stream().filter(IndexType.WORKING::is).findFirst().orElse("");
        final String live = names.stream().filter(IndexType.LIVE::is).findFirst().orElse("");
        return "[" + working + "," + live + "]";
    }

    @CloseDBIfOpened
    public static Map<String, Object> getProcessIndexationMap() throws DotDataException {
        Map<String, Object> theMap = new Hashtable<>();
        boolean inFullReindexation = inFullReindexation();
        theMap.put("inFullReindexation", inFullReindexation);

        theMap.put("errorCount", APILocator.getReindexQueueAPI().failedRecordCount());
        
        
        // no reason to hit db if not needed
        if (inFullReindexation) {
            final int countToIndex = getContentCountToIndex();
            final String timeElapsed = indexAPI().reindexTimeElapsed().orElse("n/a");
            theMap.put("contentCountToIndex", countToIndex);
            theMap.put("lastIndexationProgress", getLastIndexationProgress(countToIndex));
            theMap.put("currentIndexPath", currentIndexPath());
            theMap.put("newIndexPath", getNewIndexPath());
            theMap.put("reindexTimeElapsed",timeElapsed );
        }
        return theMap;
    }
}
