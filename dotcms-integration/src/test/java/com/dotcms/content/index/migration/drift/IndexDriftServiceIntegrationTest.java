package com.dotcms.content.index.migration.drift;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.dotcms.DataProviderWeldRunner;
import com.dotcms.IntegrationTestBase;
import com.dotcms.content.index.IndexConfigHelper.MigrationPhase;
import com.dotcms.content.index.opensearch.ContentletIndexOperationsOS;
import com.dotcms.content.index.opensearch.OSClientProvider;
import com.dotcms.contenttype.model.type.ContentType;
import com.dotcms.datagen.ContentTypeDataGen;
import com.dotcms.datagen.ContentletDataGen;
import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.common.reindex.ReindexThread;
import com.dotmarketing.portlets.contentlet.model.IndexPolicy;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.util.UUIDGenerator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import javax.enterprise.context.ApplicationScoped;
import javax.inject.Inject;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch.core.CountRequest;
import org.opensearch.client.opensearch.indices.DeleteIndexRequest;
import org.opensearch.client.opensearch.indices.RefreshRequest;

/**
 * End-to-end drift walks against a live OpenSearch and the real database.
 *
 * <p>Each test creates its own OpenSearch index with the key fields mapped as the content mapping
 * maps them, seeds documents for content it created, and points the service at that index. A content
 * type filter keeps the walk to the test's own content, so the rest of the database (whose documents
 * are not in the test index) does not show up as missing. The scenarios: one document of each status
 * is found and nothing else; a synchronized set including {@code SYSTEM_HOST} returns nothing;
 * unpublished content still in the live index is extra; filters that match nothing return nothing;
 * a small limit walks every row exactly once; and a walk changes nothing.</p>
 *
 * <p>Needs a live OpenSearch: registered in {@link com.dotcms.OpenSearchUpgradeSuite}. In that suite
 * the legacy Elasticsearch client points at the OpenSearch 3.x container and cannot index content, so
 * test content is saved with {@link IndexPolicy#DEFER} while the reindex thread is paused: the
 * database rows exist, nothing is written to any index, and the queue rows it leaves are removed after
 * each test. The test index is the only index drift reads.</p>
 */
@ApplicationScoped
@RunWith(DataProviderWeldRunner.class)
public class IndexDriftServiceIntegrationTest extends IntegrationTestBase {

    private static final DriftLimits LIMITS =
            new DriftLimits(Duration.ofSeconds(10), Duration.ofSeconds(5), Duration.ofSeconds(5));

    private static final DriftGuard PASS_THROUGH = new DriftGuard() {
        @Override
        public <T> T run(final Function<DriftLimits, T> walk) {
            return walk.apply(LIMITS);
        }
    };

    @Inject
    private OSClientProvider clientProvider;

    @Inject
    private ContentletIndexOperationsOS opsOS;

    private OpenSearchClient client;
    private String testIndex;
    private final List<Contentlet> createdContent = new ArrayList<>();
    private final List<ContentType> createdTypes = new ArrayList<>();

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        ReindexThread.pause();
    }

    @AfterClass
    public static void resumeReindex() {
        ReindexThread.unpause();
    }

    @Before
    public void setUp() throws Exception {
        client = clientProvider.getClient();
        testIndex = opsOS.toPhysicalName("drift_" + UUID.randomUUID().toString()
                .replace("-", "").substring(0, 8));
        client.indices().create(c -> c.index(testIndex).mappings(m -> m
                .properties(DriftOpenSearchRequests.IDENTIFIER_FIELD, p -> p.keyword(k -> k))
                .properties(DriftOpenSearchRequests.LANGUAGE_FIELD, p -> p.long_(l -> l))
                .properties(DriftOpenSearchRequests.VARIANT_FIELD, p -> p.keyword(k -> k))
                .properties(DriftOpenSearchRequests.INODE_FIELD, p -> p.keyword(k -> k))
                .properties(DriftOpenSearchRequests.CONTENT_TYPE_FIELD, p -> p.keyword(k -> k))));
    }

    @After
    public void tearDown() throws Exception {
        client.indices().delete(DeleteIndexRequest.of(d -> d.index(testIndex).ignoreUnavailable(true)));
        for (final Contentlet c : createdContent) {
            try {
                c.setIndexPolicy(IndexPolicy.DEFER);
                APILocator.getContentletAPI().destroy(c, APILocator.systemUser(), false);
            } catch (final Exception e) {
                // best effort: the content type removal below takes what is left
            }
            new DotConnect().setSQL("DELETE FROM dist_reindex_journal WHERE ident_to_index = ?")
                    .addParam(c.getIdentifier()).loadResult();
        }
        for (final ContentType t : createdTypes) {
            ContentTypeDataGen.remove(t, true);
        }
        createdContent.clear();
        createdTypes.clear();
    }

    // ---------------------------------------------------------------- helpers

    private IndexDriftService service() {
        final DriftDatabase database = new PostgresDriftDatabase();
        final DriftIndex index = new OpenSearchDriftIndex(client, () -> LIMITS.osCancel());
        return new IndexDriftService(() -> MigrationPhase.PHASE_1_DUAL_WRITE_ES_READS,
                slot -> Optional.of(testIndex), name -> true, () -> false,
                new DriftPageStep(database, index), new DriftReverseStep(database, index),
                rows -> rows, PASS_THROUGH, Clock.systemUTC());
    }

    /** Walks the whole slot, following cursors, and returns every row. */
    private List<IndexDriftRow> walk(final DriftSlot slot, final int limit, final DriftFilters filters) {
        final List<IndexDriftRow> rows = new ArrayList<>();
        String cursor = null;
        int calls = 0;
        do {
            final IndexDriftPage page = service().run(
                    new IndexDriftService.Request(slot, limit, cursor, filters));
            assertTrue("a page never exceeds the limit", page.rows().size() <= limit);
            rows.addAll(page.rows());
            cursor = page.cursor();
            assertTrue("walk did not finish", ++calls < 10_000);
        } while (cursor != null);
        return rows;
    }

    private ContentType newType() {
        final ContentType type = new ContentTypeDataGen().nextPersisted();
        createdTypes.add(type);
        return type;
    }

    private Contentlet newContent(final ContentType type) {
        final Contentlet c = new ContentletDataGen(type).setPolicy(IndexPolicy.DEFER).nextPersisted();
        createdContent.add(c);
        return c;
    }

    /** Writes a document the way the content mapping stores it: lower-cased values, original-case id. */
    private void indexDoc(final String id, final String identifier, final long lang, final String variant,
            final String inode, final String contentType) throws Exception {
        final Map<String, Object> doc = new HashMap<>();
        if (identifier != null) {
            doc.put(DriftOpenSearchRequests.IDENTIFIER_FIELD, identifier.toLowerCase());
            doc.put(DriftOpenSearchRequests.LANGUAGE_FIELD, lang);
            doc.put(DriftOpenSearchRequests.VARIANT_FIELD, variant.toLowerCase());
        }
        if (inode != null) {
            doc.put(DriftOpenSearchRequests.INODE_FIELD, inode.toLowerCase());
        }
        doc.put(DriftOpenSearchRequests.CONTENT_TYPE_FIELD, contentType.toLowerCase());
        client.index(i -> i.index(testIndex).id(id).document(doc));
    }

    private void indexDocOf(final Contentlet c, final String inode) throws Exception {
        indexDoc(IndexDocumentId.of(c.getIdentifier(), c.getLanguageId(), c.getVariantId()),
                c.getIdentifier(), c.getLanguageId(), c.getVariantId(), inode,
                c.getContentType().variable());
    }

    private void refresh() throws Exception {
        client.indices().refresh(RefreshRequest.of(r -> r.index(testIndex)));
    }

    private static Map<String, IndexDriftRow.Status> byDocument(final List<IndexDriftRow> rows) {
        return rows.stream().collect(Collectors.toMap(
                r -> r.identifier() != null ? r.identifier() : r.documentId(), IndexDriftRow::status));
    }

    // ------------------------------------------------------------------ tests

    /**
     * One document of each kind is found, and nothing else: missing from the index, in the index
     * with no database row, indexed at an older inode, and a document without an identifier.
     */
    @Test
    public void seededDrift_eachStatusFound_andNothingElse() throws Exception {
        final ContentType type = newType();
        final Contentlet inSync = newContent(type);
        final Contentlet missing = newContent(type);
        final Contentlet stale = newContent(type);
        indexDocOf(inSync, inSync.getInode());
        indexDocOf(stale, UUIDGenerator.generateUuid());
        final String orphanIdentifier = UUIDGenerator.generateUuid();
        indexDoc(orphanIdentifier + "_1_DEFAULT", orphanIdentifier, 1, "DEFAULT",
                UUIDGenerator.generateUuid(), type.variable());
        final String noIdentifierDoc = "no-identifier-" + UUIDGenerator.shorty();
        indexDoc(noIdentifierDoc, null, 1, "DEFAULT", UUIDGenerator.generateUuid(), type.variable());
        refresh();

        final List<IndexDriftRow> rows = walk(DriftSlot.WORKING, 1000,
                new DriftFilters(type.variable(), null));

        assertEquals(Map.of(
                missing.getIdentifier(), IndexDriftRow.Status.MISSING,
                stale.getIdentifier(), IndexDriftRow.Status.STALE,
                orphanIdentifier, IndexDriftRow.Status.EXTRA,
                noIdentifierDoc, IndexDriftRow.Status.EXTRA), byDocument(rows));
        final IndexDriftRow staleRow = rows.stream()
                .filter(r -> stale.getIdentifier().equals(r.identifier())).findFirst().orElseThrow();
        assertEquals(stale.getInode(), staleRow.inode());
        final IndexDriftRow extraRow = rows.stream()
                .filter(r -> orphanIdentifier.equals(r.identifier())).findFirst().orElseThrow();
        assertEquals(orphanIdentifier + "_1_DEFAULT", extraRow.documentId());
        assertEquals("DEFAULT", extraRow.variantId());
    }

    /**
     * Every site, including {@code SYSTEM_HOST} whose identifier is not hexadecimal, indexed exactly
     * as the database holds it: the walk reports nothing (SC-002 under the CI collation).
     */
    @Test
    public void synchronizedSites_includingSystemHost_noRows() throws Exception {
        final List<Map<String, Object>> sites = new DotConnect().setSQL(
                "SELECT cvi.identifier, cvi.lang, cvi.variant_id, cvi.working_inode"
                + " FROM contentlet_version_info cvi JOIN identifier i ON i.id = cvi.identifier"
                + " WHERE i.asset_subtype = ?").addParam("Host").loadObjectResults();
        assertTrue("SYSTEM_HOST must be among the rows",
                sites.stream().anyMatch(r -> "SYSTEM_HOST".equals(r.get("identifier"))));
        for (final Map<String, Object> s : sites) {
            final String identifier = (String) s.get("identifier");
            final long lang = ((Number) s.get("lang")).longValue();
            final String variant = (String) s.get("variant_id");
            indexDoc(IndexDocumentId.of(identifier, lang, variant), identifier, lang, variant,
                    (String) s.get("working_inode"), "Host");
        }
        refresh();

        assertEquals(List.of(), walk(DriftSlot.WORKING, 1000, new DriftFilters("Host", null)));
    }

    /**
     * Content with no live version in the database whose document is in the live index is extra;
     * published content with its live document is not reported. The unpublished case is content
     * that was never published: unpublishing through the API would remove the live document through
     * the legacy client, which cannot write to this suite's OpenSearch 3.x container.
     */
    @Test
    public void liveSlot_noLiveVersionButIndexed_isExtra() throws Exception {
        final ContentType type = newType();
        final Contentlet published = ContentletDataGen.publish(newContent(type), IndexPolicy.DEFER);
        final Contentlet notLive = newContent(type);
        indexDocOf(published, published.getInode());
        indexDocOf(notLive, notLive.getInode());
        refresh();

        final List<IndexDriftRow> rows = walk(DriftSlot.LIVE, 1000,
                new DriftFilters(type.variable(), null));

        assertEquals(Map.of(notLive.getIdentifier(), IndexDriftRow.Status.EXTRA), byDocument(rows));
    }

    /**
     * Content with only a working version whose document is not in the index is missing from the
     * working slot, and the live slot does not report it at all: it has nothing to publish.
     */
    @Test
    public void workingOnly_notIndexed_missingOnWorkingOnly() throws Exception {
        final ContentType type = newType();
        final Contentlet workingOnly = newContent(type);
        refresh();
        final DriftFilters filters = new DriftFilters(type.variable(), null);

        assertEquals(Map.of(workingOnly.getIdentifier(), IndexDriftRow.Status.MISSING),
                byDocument(walk(DriftSlot.WORKING, 1000, filters)));
        assertEquals(List.of(), walk(DriftSlot.LIVE, 1000, filters));
    }

    /** A {@code since} far in the future and an unknown type both answer with no rows. */
    @Test
    public void filtersMatchingNothing_noRows() throws Exception {
        final ContentType type = newType();
        newContent(type);
        refresh();
        final Instant future = Instant.now().plus(365, ChronoUnit.DAYS);

        final IndexDriftPage first = service().run(new IndexDriftService.Request(DriftSlot.WORKING,
                1000, null, new DriftFilters(type.variable(), future)));
        assertTrue(first.notices().contains(IndexDriftService.NOTICE_SINCE_NO_EXTRA));
        assertEquals(List.of(), walk(DriftSlot.WORKING, 1000, new DriftFilters(type.variable(), future)));
        assertEquals(List.of(), walk(DriftSlot.WORKING, 1000,
                new DriftFilters("noSuchType" + UUIDGenerator.shorty(), null)));
    }

    /** A limit of one walks every drifting row exactly once across many calls. */
    @Test
    public void smallLimit_everyRowExactlyOnce() throws Exception {
        final ContentType type = newType();
        final Set<String> expected = new HashSet<>();
        for (int i = 0; i < 4; i++) {
            expected.add(newContent(type).getIdentifier());
        }
        for (int i = 0; i < 3; i++) {
            final String id = UUIDGenerator.generateUuid();
            indexDoc(id + "_1_DEFAULT", id, 1, "DEFAULT", UUIDGenerator.generateUuid(), type.variable());
            expected.add(id);
        }
        refresh();

        final List<IndexDriftRow> rows = walk(DriftSlot.WORKING, 1, new DriftFilters(type.variable(), null));

        assertEquals(expected.size(), rows.size());
        assertEquals(expected, rows.stream().map(IndexDriftRow::identifier).collect(Collectors.toSet()));
    }

    /** A walk writes nothing: database rows, queue rows and the index are unchanged (SC-006). */
    @Test
    public void walk_changesNothing() throws Exception {
        final ContentType type = newType();
        final Contentlet c = newContent(type);
        indexDocOf(c, UUIDGenerator.generateUuid());
        refresh();
        final long cviBefore = count("SELECT count(*) AS n FROM contentlet_version_info");
        final long queueBefore = count("SELECT count(*) AS n FROM dist_reindex_journal");
        final long docsBefore = client.count(CountRequest.of(r -> r.index(testIndex))).count();
        final String inodeBefore = workingInode(c.getIdentifier());

        assertFalse(walk(DriftSlot.WORKING, 1000, new DriftFilters(type.variable(), null)).isEmpty());

        assertEquals(cviBefore, count("SELECT count(*) AS n FROM contentlet_version_info"));
        assertEquals(queueBefore, count("SELECT count(*) AS n FROM dist_reindex_journal"));
        refresh();
        assertEquals(docsBefore, client.count(CountRequest.of(r -> r.index(testIndex))).count());
        assertEquals(inodeBefore, workingInode(c.getIdentifier()));
    }

    /** The last page of a walk carries no cursor. */
    @Test
    public void lastPage_noCursor() throws Exception {
        final ContentType type = newType();
        newContent(type);
        refresh();
        String cursor = null;
        IndexDriftPage page;
        do {
            page = service().run(new IndexDriftService.Request(DriftSlot.WORKING, 1000, cursor,
                    new DriftFilters(type.variable(), null)));
            cursor = page.cursor();
        } while (cursor != null);
        assertNull(page.cursor());
        assertEquals(testIndex, page.index());
    }

    private static long count(final String sql) throws Exception {
        return ((Number) new DotConnect().setSQL(sql).loadObjectResults().get(0).get("n")).longValue();
    }

    private static String workingInode(final String identifier) throws Exception {
        return (String) new DotConnect()
                .setSQL("SELECT working_inode FROM contentlet_version_info WHERE identifier = ?")
                .addParam(identifier).loadObjectResults().get(0).get("working_inode");
    }
}
