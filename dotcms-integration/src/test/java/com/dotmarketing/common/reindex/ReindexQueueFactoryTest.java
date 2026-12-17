package com.dotmarketing.common.reindex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.datagen.FolderDataGen;
import com.dotcms.datagen.SiteDataGen;
import com.dotcms.util.IntegrationTestInitService;
import com.dotcms.util.VoidDelegate;
import com.dotmarketing.beans.Host;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.common.reindex.ReindexQueueFactory.Priority;
import com.dotmarketing.db.HibernateUtil;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.folders.model.Folder;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.UUIDGenerator;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Checks the journal rows {@link ReindexQueueFactory} writes when content is queued in bulk, and
 * the release of stale claims.
 *
 * <p>The journal is shared with every other writer, so nothing here assumes it is empty: each test
 * reads only the rows for identifiers it created, and only rows added by the call under test.
 * Every call except {@link ReindexQueueFactory#addAllToReindexQueue()} and
 * {@link ReindexQueueFactory#requeueStaleReindexRecords()} is scoped to content the class created
 * (its own content type, folders and site), so the cleanup deletes the journal rows by those
 * identifiers alone. Those two act on the whole journal and cannot be scoped: {@code
 * addAllToReindexQueue} queues every contentlet in the instance, and {@code
 * requeueStaleReindexRecords} releases every stale claim. Their tests run the call in a
 * transaction they roll back, so nothing the call changes is committed or seen by another
 * connection.</p>
 */
public class ReindexQueueFactoryTest {

    private static final ReindexQueueFactory factory = new ReindexQueueFactory();

    private static final String OTHER_SERVER = "reindex-queue-factory-test-server";

    private static ContentType contentType;

    private static final List<Folder> folders = new ArrayList<>();

    private static final List<Host> sites = new ArrayList<>();

    /**
     * Identifiers the class created, in every test so far; every journal row for them belongs to
     * the class. A call scoped to the content type queues all of its content, including what
     * earlier tests created.
     */
    private static final Set<String> ownedIdentifiers = new LinkedHashSet<>();

    /** Highest journal id before the call under test; the call adds rows above it. */
    private long assertionWatermark;

    /**
     * Starts the application and creates the content type every test adds content to.
     *
     * @throws Exception if the application cannot start
     */
    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        contentType = new ContentTypeDataGen().nextPersisted();
    }

    /**
     * Removes the sites, folders and content type the tests created, which also removes their
     * content.
     *
     * @throws Exception if a site cannot be removed
     */
    @AfterClass
    public static void removeTestData() throws Exception {
        for (final Host site : sites) {
            APILocator.getHostAPI().archive(site, APILocator.systemUser(), false);
            APILocator.getHostAPI().delete(site, APILocator.systemUser(), false);
        }
        folders.forEach(FolderDataGen::remove);
        ContentTypeDataGen.remove(contentType);
    }

    /**
     * Pauses the reindex thread so it does not drain the rows under test, and keeps the factory
     * calls from unpausing it.
     */
    @Before
    public void pauseReindex() {
        Config.setProperty("ALLOW_MANUAL_REINDEX_UNPAUSE", true);
        ReindexThread.pause();
        assertionWatermark = 0;
    }

    /**
     * Deletes the journal rows for the identifiers the class created, and resumes the reindex
     * thread. Rows for any other identifier, such as the saves of content other tests created,
     * are kept.
     *
     * @throws DotDataException if the rows cannot be deleted
     */
    @After
    public void removeQueuedRowsAndResume() throws DotDataException {
        try {
            for (final String identifier : ownedIdentifiers) {
                new DotConnect().setSQL("delete from dist_reindex_journal where ident_to_index = ?")
                        .addParam(identifier).loadResult();
            }
        } finally {
            ReindexThread.unpause();
            Config.setProperty("ALLOW_MANUAL_REINDEX_UNPAUSE", false);
        }
    }

    /**
     * Method to test: {@link ReindexQueueFactory#requeueStaleReindexRecords()}
     * Given Scenario: three rows claimed by another server: one claimed a day ago, one claimed
     * just now, and one claimed a day ago but parked past its retry attempts.
     * Expected Result: only the old, unparked claim is released; the recent claim and the parked
     * row keep their server. The call releases stale claims across the whole journal, including
     * rows other writers own, so the call and the assertions run in one transaction that is
     * rolled back: the factory joins it, and nothing it changes is committed.
     *
     * @throws DotDataException if the journal cannot be read or written
     */
    @Test
    public void testRequeueStaleReindexRecords() throws DotDataException {
        final Date dayAgo = new Date(System.currentTimeMillis() - 24L * 60 * 60 * 1000);
        final String stale = insertClaimedRow(Priority.REINDEX.dbValue(), dayAgo);
        final String recent = insertClaimedRow(Priority.REINDEX.dbValue(), new Date());
        final String parked = insertClaimedRow(Priority.ERROR.dbValue() + Priority.REINDEX.dbValue(),
                dayAgo);

        HibernateUtil.startTransaction();
        try {
            factory.requeueStaleReindexRecords();

            assertNull("A claim older than the requeue age must be released", serverOf(stale));
            assertEquals("A recent claim must be kept", OTHER_SERVER, serverOf(recent));
            assertEquals("A parked row must not be requeued", OTHER_SERVER, serverOf(parked));
        } finally {
            // Also closes the connection, so the cleanup that follows runs on a fresh one.
            HibernateUtil.rollbackTransaction();
        }
        assertEquals("The rollback must restore the released claim", OTHER_SERVER,
                serverOf(stale));
    }

    /**
     * Method to test: {@link ReindexQueueFactory#refreshContentUnderHost(Host)}
     * Given Scenario: a contentlet on a new site.
     * Expected Result: the contentlet is queued once at STRUCTURE priority, and every row the call
     * added is stamped with the time it was queued.
     *
     * @throws DotDataException if the journal cannot be read or written
     * @throws DotSecurityException if the default site cannot be read
     */
    @Test
    public void testRefreshContentUnderHost() throws DotDataException, DotSecurityException {
        final Host host = new SiteDataGen().nextPersisted();
        sites.add(host);
        final Contentlet contentlet = new ContentletDataGen(contentType.id()).host(host)
                .nextPersisted();
        ownedIdentifiers.add(contentlet.getIdentifier());
        ownedIdentifiers.addAll(new DotConnect()
                .setSQL("select id from identifier where host_inode = ?")
                .addParam(host.getIdentifier()).loadObjectResults().stream()
                .map(row -> row.get("id").toString()).collect(Collectors.toList()));
        ownedIdentifiers.addAll(new DotConnect()
                .setSQL("select asset_id from permission_reference where reference_id = ?")
                .addParam(host.getIdentifier()).loadObjectResults().stream()
                .map(row -> row.get("asset_id").toString()).collect(Collectors.toList()));

        queue(() -> factory.refreshContentUnderHost(host));

        assertQueuedOnce(contentlet, Priority.STRUCTURE);
        assertQueuedRowsStampedNow();
    }

    /**
     * Method to test: {@link ReindexQueueFactory#refreshContentUnderFolderPath(String, String)}
     * Given Scenario: a contentlet in a new folder.
     * Expected Result: the contentlet is queued once at NORMAL priority, stamped with the time it
     * was queued.
     *
     * @throws DotDataException if the journal cannot be read or written
     * @throws DotSecurityException if the default site cannot be read
     */
    @Test
    public void testRefreshContentUnderFolderPath() throws DotDataException, DotSecurityException {
        final Folder folder = newFolder();
        final Contentlet contentlet = newContentlet(folder);

        queue(() -> factory.refreshContentUnderFolderPath(folder.getHostId(), folder.getPath()));

        assertQueuedOnce(contentlet, Priority.NORMAL);
        assertQueuedRowsStampedNow();
    }

    /**
     * Method to test: {@link ReindexQueueFactory#refreshContentUnderFolder(Folder)}
     * Given Scenario: a contentlet in a new folder.
     * Expected Result: the contentlet is queued once at NORMAL priority, stamped with the time it
     * was queued.
     *
     * @throws DotDataException if the journal cannot be read or written
     * @throws DotSecurityException if the default site cannot be read
     */
    @Test
    public void testRefreshContentUnderFolder() throws DotDataException, DotSecurityException {
        final Folder folder = newFolder();
        final Contentlet contentlet = newContentlet(folder);

        queue(() -> factory.refreshContentUnderFolder(folder));

        assertQueuedOnce(contentlet, Priority.NORMAL);
        assertQueuedRowsStampedNow();
    }

    /**
     * Method to test: {@link ReindexQueueFactory#addStructureReindexEntries(ContentType)}
     * Given Scenario: a contentlet of the test's content type.
     * Expected Result: the contentlet is queued once at STRUCTURE priority.
     *
     * @throws DotDataException if the journal cannot be read or written
     * @throws DotSecurityException never, as the call under test checks no permissions
     */
    @Test
    public void testAddStructureReindexEntries() throws DotDataException, DotSecurityException {
        final Contentlet contentlet = newContentlet(null);

        queue(() -> factory.addStructureReindexEntries(contentType));

        assertQueuedOnce(contentlet, Priority.STRUCTURE);
    }

    /**
     * Method to test: {@link ReindexQueueFactory#addAllToReindexQueue()}
     * Given Scenario: a contentlet exists.
     * Expected Result: the contentlet is queued once at REINDEX priority. The call queues every
     * contentlet in the instance, which the test cannot scope, so the call and the assertion run
     * in one transaction that is rolled back: the rows are never committed, so no other
     * connection reads or claims them and nothing anyone else queued is removed. The factory
     * writes through the thread's connection, and with manual unpause allowed it registers no
     * commit listener.
     *
     * @throws DotDataException if the journal cannot be read or written
     * @throws DotSecurityException never, as the call under test checks no permissions
     */
    @Test
    public void testAddAllToReindexQueue() throws DotDataException, DotSecurityException {
        final Contentlet contentlet = newContentlet(null);

        HibernateUtil.startTransaction();
        try {
            queue(factory::addAllToReindexQueue);

            assertQueuedOnce(contentlet, Priority.REINDEX);
        } finally {
            // Also closes the connection, so the cleanup that follows runs on a fresh one.
            HibernateUtil.rollbackTransaction();
        }
    }

    /**
     * Runs the call under test, recording the journal's highest id before it, so the assertions
     * see only the rows the call adds.
     *
     * @param call the factory call under test
     * @throws DotDataException if the journal cannot be read or the call fails
     * @throws DotSecurityException if the call fails a permission check
     */
    private void queue(final VoidDelegate call) throws DotDataException, DotSecurityException {
        assertionWatermark = maxJournalId();
        call.execute();
    }

    /**
     * Creates a contentlet of the test's content type, recorded as owned by the test.
     *
     * @param folder the folder to create it in, or null for the default site's root
     * @return the new contentlet
     */
    private Contentlet newContentlet(final Folder folder) {
        final ContentletDataGen dataGen = new ContentletDataGen(contentType.id());
        final Contentlet contentlet = (folder == null ? dataGen : dataGen.folder(folder))
                .nextPersisted();
        ownedIdentifiers.add(contentlet.getIdentifier());
        return contentlet;
    }

    /**
     * Returns the highest id in the journal.
     *
     * @return the highest id, or 0 when the journal is empty
     * @throws DotDataException if the journal cannot be read
     */
    private static long maxJournalId() throws DotDataException {
        return Long.parseLong(new DotConnect()
                .setSQL("select coalesce(max(id), 0) as max_id from dist_reindex_journal")
                .loadObjectResults().get(0).get("max_id").toString());
    }

    /**
     * Asserts that the method under test queued the contentlet exactly once, at the given
     * priority. On failure the message lists every row queued for the contentlet during the test.
     *
     * @param contentlet the contentlet that must be queued
     * @param priority the priority it must be queued at
     * @throws DotDataException if the journal cannot be read
     */
    private void assertQueuedOnce(final Contentlet contentlet, final Priority priority)
            throws DotDataException {
        final List<Map<String, Object>> rows = new DotConnect()
                .setSQL("select id, priority from dist_reindex_journal"
                        + " where id > ? and ident_to_index = ? order by id")
                .addParam(assertionWatermark).addParam(contentlet.getIdentifier())
                .loadObjectResults();
        assertEquals("Rows queued for " + contentlet.getIdentifier() + " above journal id "
                + assertionWatermark + ": " + rows, 1, rows.size());
        assertEquals("Priority of the row queued for " + contentlet.getIdentifier(),
                priority.dbValue(), Integer.parseInt(rows.get(0).get("priority").toString()));
    }

    /**
     * Asserts that every row the method under test added for an identifier the class owns carries
     * the time it was queued. Rows for other identifiers are not read, as another writer can add
     * rows above the watermark with an older time. The column defaults to the current date, so a
     * row an INSERT leaves unstamped reads as midnight, which is more than a minute ago for all
     * but the first minute of the day.
     *
     * @throws DotDataException if the journal cannot be read
     */
    private void assertQueuedRowsStampedNow() throws DotDataException {
        assertFalse("The class must own at least one identifier for the check to mean anything",
                ownedIdentifiers.isEmpty());
        final String placeholders = ownedIdentifiers.stream().map(identifier -> "?")
                .collect(Collectors.joining(", "));
        final DotConnect dotConnect = new DotConnect()
                .setSQL("select id, ident_to_index, time_entered from dist_reindex_journal"
                        + " where id > ? and ident_to_index in (" + placeholders + ")"
                        + " and time_entered < now() - interval '1 minute'")
                .addParam(assertionWatermark);
        ownedIdentifiers.forEach(dotConnect::addParam);
        final List<Map<String, Object>> unstamped = dotConnect.loadObjectResults();
        assertEquals("journal rows not stamped with the time they were queued: " + unstamped,
                0, unstamped.size());
    }

    /**
     * Creates a folder on the default site, recorded for removal after the class.
     *
     * @return the new folder
     * @throws DotDataException if the default site cannot be read
     * @throws DotSecurityException if the default site cannot be read
     */
    private static Folder newFolder() throws DotDataException, DotSecurityException {
        final Host host = APILocator.getHostAPI()
                .findDefaultHost(APILocator.systemUser(), false);
        final Folder folder = new FolderDataGen().site(host)
                .name("reindexQueueFactoryTest" + System.currentTimeMillis()).nextPersisted();
        folders.add(folder);
        return folder;
    }

    /**
     * Inserts a journal row for a new identifier, claimed by another server at the given time,
     * and records the identifier as owned by the test.
     *
     * @param priority the row's priority
     * @param claimedAt the row's queue time
     * @return the row's identifier
     * @throws DotDataException if the row cannot be written
     */
    private String insertClaimedRow(final int priority, final Date claimedAt)
            throws DotDataException {
        final String identifier = UUIDGenerator.generateUuid();
        ownedIdentifiers.add(identifier);
        new DotConnect().setSQL("insert into dist_reindex_journal"
                        + " (inode_to_index, ident_to_index, priority, dist_action, serverid,"
                        + " time_entered) values (?, ?, ?, 1, ?, ?)")
                .addParam(identifier).addParam(identifier).addParam(priority)
                .addParam(OTHER_SERVER).addParam(claimedAt)
                .loadResult();
        return identifier;
    }

    /**
     * Returns the server that holds the journal row for an identifier.
     *
     * @param identifier the row's identifier
     * @return the server id, or null when the row is unclaimed
     * @throws DotDataException if the journal cannot be read
     */
    private static String serverOf(final String identifier) throws DotDataException {
        final Object server = new DotConnect()
                .setSQL("select serverid from dist_reindex_journal where ident_to_index = ?")
                .addParam(identifier).loadObjectResults().get(0).get("serverid");
        return server == null ? null : server.toString();
    }
}
