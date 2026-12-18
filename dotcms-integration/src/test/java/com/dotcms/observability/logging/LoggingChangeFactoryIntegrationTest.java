package com.dotcms.observability.logging;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.dotcms.cdi.CDIUtils;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.UUIDGenerator;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Integration tests for the retention sweep of {@link LoggingChangeFactory} (FR-034, research.md R-17): record entries
 * and ended changes older than {@code OBSERVABILITY_LOGGING_RECORD_RETENTION_DAYS} (default 30, never below 30) are
 * deleted, active changes are kept whatever their age, and node-state rows of servers no longer registered go.
 */
public class LoggingChangeFactoryIntegrationTest {

    private static final String RETENTION = "OBSERVABILITY_LOGGING_RECORD_RETENTION_DAYS";
    private static final Instant NOW = Instant.now();

    private final List<String> changeIds = new ArrayList<>();
    private String oldRecordChange;
    private String recentRecordChange;
    private String oldEnded;
    private String recentEnded;
    private String oldActive;
    private String goneServer;
    private String myServer;

    @BeforeClass
    public static void prepare() throws Exception {
        LoggingTestSupport.prepare();
    }

    @AfterClass
    public static void cleanUp() throws Exception {
        LoggingTestSupport.cleanUp();
    }

    @Before
    public void insertRows() throws Exception {
        oldRecordChange = record(NOW.minus(Duration.ofDays(31)));
        recentRecordChange = record(NOW.minus(Duration.ofDays(29)));
        oldEnded = change("TURNED_OFF", NOW.minus(Duration.ofDays(31)));
        recentEnded = change("ENDED_BY_TIME", NOW.minus(Duration.ofDays(29)));
        oldActive = change("ACTIVE", NOW.minus(Duration.ofDays(31)));
        goneServer = "gone-" + UUIDGenerator.shorty();
        myServer = APILocator.getServerAPI().readServerId();
        nodeState(goneServer);
        nodeState(myServer);
        DbConnectionFactory.commit();
    }

    @After
    public void deleteRows() throws Exception {
        Config.setProperty(RETENTION, null);
        for (final String id : changeIds) {
            new DotConnect().setSQL("DELETE FROM logging_change_record WHERE change_id = ?").addParam(id).loadResult();
            new DotConnect().setSQL("DELETE FROM logging_change WHERE id = ?").addParam(id).loadResult();
        }
        new DotConnect().setSQL("DELETE FROM logging_node_state WHERE server_id = ?").addParam(goneServer).loadResult();
        DbConnectionFactory.commit();
    }

    /**
     * Given: the retention setting absent.
     * When:  the sweep runs.
     * Then:  entries and ended changes older than 30 days are deleted, younger ones and old active changes are kept,
     *        and only the node-state row of the unregistered server is deleted.
     */
    @Test
    public void purge_defaultRetentionIs30Days() throws Exception {
        purge();

        assertEquals(0, recordCount(oldRecordChange));
        assertEquals(1, recordCount(recentRecordChange));
        assertEquals(0, changeCount(oldEnded));
        assertEquals(1, changeCount(recentEnded));
        assertEquals(1, changeCount(oldActive));
        assertEquals(0, nodeStateCount(goneServer));
        assertEquals(1, nodeStateCount(myServer));
    }

    /**
     * Given: the retention set to 10 days.
     * When:  the sweep runs.
     * Then:  it behaves as 30: the 29-day-old rows are kept.
     */
    @Test
    public void purge_lowerSettingIsRaisedTo30() throws Exception {
        Config.setProperty(RETENTION, "10");

        purge();

        assertEquals(1, recordCount(recentRecordChange));
        assertEquals(1, changeCount(recentEnded));
        assertEquals(0, recordCount(oldRecordChange));
    }

    /**
     * Given: the retention set to 60 days.
     * When:  the sweep runs.
     * Then:  the 31-day-old rows are kept.
     */
    @Test
    public void purge_higherSettingKeepsMore() throws Exception {
        Config.setProperty(RETENTION, "60");

        purge();

        assertEquals(1, recordCount(oldRecordChange));
        assertEquals(1, changeCount(oldEnded));
    }

    private static void purge() throws Exception {
        CDIUtils.getBeanThrows(LoggingChangeFactory.class).purge(Instant.now());
        DbConnectionFactory.commit();
    }

    private String record(final Instant occurredAt) throws Exception {
        final String changeId = UUIDGenerator.generateUuid();
        changeIds.add(changeId);
        new DotConnect().setSQL("INSERT INTO logging_change_record (change_id, action, kind, logger_names, origin,"
                        + " occurred_at) VALUES (?, 'LEVEL_SET', 'LEVEL', '[\"pkg\"]', 'API', ?)")
                .addParam(changeId).addParam(Timestamp.from(occurredAt)).loadResult();
        return changeId;
    }

    /**
     * Given: an ACTIVE timed change whose end time has passed, its version drawn from the sequence like every write's.
     * When:  it is ended by time.
     * Then:  it is ENDED_BY_TIME with a higher version, so a node's confirmation of the earlier version no longer counts
     *        as having seen the end.
     */
    @Test
    public void endByTime_advancesTheVersion() throws Exception {
        final LoggingChangeFactory factory = CDIUtils.getBeanThrows(LoggingChangeFactory.class);
        final long version = factory.nextVersion();
        final String id = expiredTimedChange(version);

        assertTrue(factory.endByTime(id, myServer));

        final LoggingChange ended = factory.find(id).orElseThrow();
        assertEquals(ChangeStatus.ENDED_BY_TIME, ended.status());
        assertTrue("version " + ended.version() + " after " + version, ended.version() > version);
    }

    /**
     * Given: an ACTIVE change that lasts until restart, its version drawn from the sequence like every write's.
     * When:  it is ended by restart.
     * Then:  it is ENDED_BY_RESTART with a higher version, as for a change that ends by time, so a node's confirmation
     *        of the earlier version no longer counts as having seen the end.
     */
    @Test
    public void endByRestart_advancesTheVersion() throws Exception {
        final LoggingChangeFactory factory = CDIUtils.getBeanThrows(LoggingChangeFactory.class);
        final long version = factory.nextVersion();
        final String id = untimedChange(version);

        factory.endByRestart(id);

        final LoggingChange ended = factory.find(id).orElseThrow();
        assertEquals(ChangeStatus.ENDED_BY_RESTART, ended.status());
        assertTrue("version " + ended.version() + " after " + version, ended.version() > version);
    }

    /**
     * Given: an ACTIVE timed change whose end time has passed, and a factory with a recording audit sink.
     * When:  it is ended by time.
     * Then:  the sink receives the one ENDED_BY_TIME record entry, as it does for a turn-on, an extension and a
     *        turn-off, and only once the end has committed.
     */
    @Test
    public void endByTime_handsTheRecordEntryToTheAuditSink() throws Exception {
        final List<LoggingChangeRecord> received = new ArrayList<>();
        final List<ChangeStatus> statusWhenCalled = new ArrayList<>();
        final LoggingChangeFactory factory = new LoggingChangeFactoryImpl(entry -> {
            received.add(entry);
            try {
                statusWhenCalled.add(CDIUtils.getBeanThrows(LoggingChangeFactory.class).find(entry.changeId())
                        .map(LoggingChange::status).orElse(null));
            } catch (final DotDataException e) {
                throw new IllegalStateException(e);
            }
        });
        final String id = expiredTimedChange(factory.nextVersion());

        assertTrue(factory.endByTime(id, myServer));

        assertEquals(1, received.size());
        assertEquals(RecordAction.ENDED_BY_TIME, received.get(0).action());
        assertEquals(id, received.get(0).changeId());
        assertTrue("the entry has the id the table gave it", received.get(0).id() > 0);
        assertEquals(List.of(ChangeStatus.ENDED_BY_TIME), statusWhenCalled);
    }

    private String expiredTimedChange(final long version) throws Exception {
        final String id = UUIDGenerator.generateUuid();
        changeIds.add(id);
        new DotConnect().setSQL("INSERT INTO logging_change (id, kind, logger_names, level, status, origin, created_by,"
                        + " created_at, ends_at, sequence, version, modified_at)"
                        + " VALUES (?, 'LEVEL', '[\"pkg\"]', 'DEBUG', 'ACTIVE', 'API', 'dotcms.org.1', ?, ?, 1, ?, ?)")
                .addParam(id).addParam(Timestamp.from(NOW.minus(Duration.ofMinutes(31))))
                .addParam(Timestamp.from(NOW.minus(Duration.ofMinutes(1)))).addParam(version)
                .addParam(Timestamp.from(NOW.minus(Duration.ofMinutes(31)))).loadResult();
        DbConnectionFactory.commit();
        return id;
    }

    private String untimedChange(final long version) throws Exception {
        final String id = UUIDGenerator.generateUuid();
        changeIds.add(id);
        new DotConnect().setSQL("INSERT INTO logging_change (id, kind, logger_names, level, status, origin, created_by,"
                        + " created_at, ends_at, sequence, version, modified_at)"
                        + " VALUES (?, 'LEVEL', '[\"pkg\"]', 'WARN', 'ACTIVE', 'API', 'dotcms.org.1', ?, NULL, 1, ?, ?)")
                .addParam(id).addParam(Timestamp.from(NOW.minus(Duration.ofMinutes(31)))).addParam(version)
                .addParam(Timestamp.from(NOW.minus(Duration.ofMinutes(31)))).loadResult();
        DbConnectionFactory.commit();
        return id;
    }

    private String change(final String status, final Instant at) throws Exception {
        final String id = UUIDGenerator.generateUuid();
        changeIds.add(id);
        final boolean ended = !"ACTIVE".equals(status);
        new DotConnect().setSQL("INSERT INTO logging_change (id, kind, logger_names, level, status, origin, created_by,"
                        + " created_at, ends_at, ended_at, sequence, version, modified_at)"
                        + " VALUES (?, 'LEVEL', '[\"pkg\"]', 'WARN', ?, 'API', 'dotcms.org.1', ?, NULL, ?, 1, 1, ?)")
                .addParam(id).addParam(status).addParam(Timestamp.from(at))
                .addParam(ended ? Timestamp.from(at) : null).addParam(Timestamp.from(at))
                .loadResult();
        return id;
    }

    private static void nodeState(final String serverId) throws Exception {
        new DotConnect().setSQL("DELETE FROM logging_node_state WHERE server_id = ?").addParam(serverId).loadResult();
        new DotConnect().setSQL("INSERT INTO logging_node_state (server_id, applied_version, applied_at)"
                        + " VALUES (?, 1, ?)")
                .addParam(serverId).addParam(Timestamp.from(NOW)).loadResult();
    }

    private static int recordCount(final String changeId) throws Exception {
        return new DotConnect().setSQL("SELECT id FROM logging_change_record WHERE change_id = ?").addParam(changeId)
                .loadObjectResults().size();
    }

    private static int changeCount(final String id) throws Exception {
        return new DotConnect().setSQL("SELECT id FROM logging_change WHERE id = ?").addParam(id)
                .loadObjectResults().size();
    }

    private static int nodeStateCount(final String serverId) throws Exception {
        return new DotConnect().setSQL("SELECT server_id FROM logging_node_state WHERE server_id = ?")
                .addParam(serverId).loadObjectResults().size();
    }
}
