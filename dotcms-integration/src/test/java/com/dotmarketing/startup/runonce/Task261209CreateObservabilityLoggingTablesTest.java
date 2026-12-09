package com.dotmarketing.startup.runonce;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.dotcms.util.IntegrationTestInitService;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.common.db.DotDatabaseMetaData;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.UUIDGenerator;
import java.sql.Connection;
import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Tests for {@link Task261209CreateObservabilityLoggingTables}, which creates the stored logging state of the
 * observability portlet: the version sequence, the change table, the record of changes and the per-node state, with
 * their indexes.
 *
 * <p>The checks of the schema the integration database was created with run in {@link #prepare()}, before any test
 * drops the tables: a fresh install builds its schema from {@code postgres.sql} and never runs startup tasks, so those
 * checks prove {@code postgres.sql} carries the same objects.</p>
 */
public class Task261209CreateObservabilityLoggingTablesTest {

    private static final String SEQUENCE = "logging_change_version_seq";
    private static final List<String> TABLES = List.of("logging_change", "logging_change_record", "logging_node_state");
    private static final List<String> INDEXES = List.of(
            "idx_logging_change_status", "uq_logging_change_active_profile", "idx_logging_change_record_time");

    private static boolean freshSchemaHadEverything;
    private static String freshSchemaMissing;
    private static boolean forceRunOnFreshSchema;

    @BeforeClass
    public static void prepare() throws Exception {
        IntegrationTestInitService.getInstance().init();
        freshSchemaMissing = missingObjects();
        freshSchemaHadEverything = freshSchemaMissing.isEmpty();
        forceRunOnFreshSchema = new Task261209CreateObservabilityLoggingTables().forceRun();
    }

    /** Leaves the schema as the rest of the suite expects it: every object present. */
    @AfterClass
    public static void restoreSchema() throws Exception {
        new Task261209CreateObservabilityLoggingTables().executeUpgrade();
    }

    /**
     * Given: the database the integration environment created from {@code postgres.sql}.
     * When:  nothing has run yet.
     * Then:  the sequence, the three tables and the three indexes exist, and {@code forceRun()} is false.
     */
    @Test
    public void freshSchemaFromPostgresSql_hasEveryObject_andTaskDoesNotRun() {
        assertTrue("postgres.sql must create " + freshSchemaMissing, freshSchemaHadEverything);
        assertFalse("forceRun must be false on a schema that already has logging_change", forceRunOnFreshSchema);
    }

    /**
     * Given: none of the objects exist (an upgrade from an older release).
     * When:  the task runs.
     * Then:  forceRun was true before and is false after, and every object exists.
     */
    @Test
    public void upgrade_createsEveryObject() throws Exception {
        dropEverything();
        final Task261209CreateObservabilityLoggingTables task = new Task261209CreateObservabilityLoggingTables();

        assertTrue("forceRun must be true when logging_change is absent", task.forceRun());
        task.executeUpgrade();

        assertEquals("", missingObjects());
        assertFalse(task.forceRun());
    }

    /**
     * Given: the objects already exist.
     * When:  the task runs a second time.
     * Then:  it does not fail and existing rows are untouched.
     */
    @Test
    public void secondRun_isANoOp() throws Exception {
        dropEverything();
        final Task261209CreateObservabilityLoggingTables task = new Task261209CreateObservabilityLoggingTables();
        task.executeUpgrade();
        final String serverId = UUIDGenerator.generateUuid();
        new DotConnect().setSQL("INSERT INTO logging_node_state (server_id, applied_version, applied_at) VALUES (?, ?, ?)")
                .addParam(serverId).addParam(7L).addParam(new Timestamp(System.currentTimeMillis())).loadResult();
        DbConnectionFactory.commit();

        task.executeUpgrade();

        assertEquals("", missingObjects());
        assertEquals(1, new DotConnect().setSQL("SELECT server_id FROM logging_node_state WHERE server_id = ?")
                .addParam(serverId).loadObjectResults().size());
        new DotConnect().setSQL("DELETE FROM logging_node_state WHERE server_id = ?").addParam(serverId).loadResult();
        DbConnectionFactory.commit();
    }

    /**
     * Given: the task has run.
     * When:  the columns of each table are read from the catalogue.
     * Then:  they are exactly those of data-model.md section 1, with their types and nullability.
     */
    @Test
    public void columns_matchTheDataModel() throws Exception {
        dropEverything();
        new Task261209CreateObservabilityLoggingTables().executeUpgrade();

        final Map<String, String> change = new LinkedHashMap<>();
        change.put("id", "character varying(36) NO");
        change.put("kind", "character varying(16) NO");
        change.put("profile_id", "character varying(64) YES");
        change.put("logger_names", "text NO");
        change.put("level", "character varying(10) NO");
        change.put("status", "character varying(20) NO");
        change.put("origin", "character varying(10) NO");
        change.put("created_by", "character varying(100) NO");
        change.put("created_by_name", "character varying(255) YES");
        change.put("created_at", "timestamp with time zone NO");
        change.put("ends_at", "timestamp with time zone YES");
        change.put("ended_at", "timestamp with time zone YES");
        change.put("ended_by", "character varying(100) YES");
        change.put("ended_by_name", "character varying(255) YES");
        change.put("sequence", "bigint NO");
        change.put("version", "bigint NO");
        change.put("modified_at", "timestamp with time zone NO");
        assertEquals(change, columns("logging_change"));

        final Map<String, String> record = new LinkedHashMap<>();
        record.put("id", "bigint NO");
        record.put("change_id", "character varying(36) NO");
        record.put("action", "character varying(20) NO");
        record.put("kind", "character varying(16) NO");
        record.put("profile_id", "character varying(64) YES");
        record.put("logger_names", "text NO");
        record.put("level", "character varying(10) YES");
        record.put("actor_id", "character varying(100) YES");
        record.put("actor_name", "character varying(255) YES");
        record.put("origin", "character varying(10) NO");
        record.put("occurred_at", "timestamp with time zone NO");
        record.put("ends_at", "timestamp with time zone YES");
        record.put("old_ends_at", "timestamp with time zone YES");
        record.put("server_id", "character varying(36) YES");
        assertEquals(record, columns("logging_change_record"));

        final Map<String, String> nodeState = new LinkedHashMap<>();
        nodeState.put("server_id", "character varying(36) NO");
        nodeState.put("applied_version", "bigint NO");
        nodeState.put("applied_at", "timestamp with time zone NO");
        nodeState.put("last_error", "character varying(1000) YES");
        assertEquals(nodeState, columns("logging_node_state"));
    }

    /**
     * Given: the task has run.
     * When:  two ACTIVE changes of one profile are inserted, and an ACTIVE change beside a turned-off one.
     * Then:  the partial unique index refuses the second ACTIVE row and accepts the turned-off one.
     */
    @Test
    public void activeProfileIndex_allowsOneActiveChangePerProfile() throws Exception {
        dropEverything();
        new Task261209CreateObservabilityLoggingTables().executeUpgrade();

        insertChange("PROFILE", "sign-in", "TURNED_OFF");
        insertChange("PROFILE", "sign-in", "ACTIVE");
        try {
            insertChange("PROFILE", "sign-in", "ACTIVE");
            fail("a second ACTIVE change of one profile must be refused");
        } catch (final DotDataException expected) {
            DbConnectionFactory.rollbackTransaction();
        }
        insertChange("LEVEL", null, "ACTIVE");
        insertChange("LEVEL", null, "ACTIVE");
        new DotConnect().setSQL("DELETE FROM logging_change").loadResult();
        DbConnectionFactory.commit();
    }

    private static void insertChange(final String kind, final String profileId, final String status)
            throws DotDataException {
        final Timestamp now = new Timestamp(System.currentTimeMillis());
        new DotConnect().setSQL("INSERT INTO logging_change (id, kind, profile_id, logger_names, level, status, origin,"
                        + " created_by, created_at, sequence, version, modified_at)"
                        + " VALUES (?, ?, ?, '[]', 'DEBUG', ?, 'PORTLET', 'dotcms.org.1', ?, 1, 1, ?)")
                .addParam(UUIDGenerator.generateUuid()).addParam(kind).addParam(profileId).addParam(status)
                .addParam(now).addParam(now)
                .loadResult();
        DbConnectionFactory.commit();
    }

    private static Map<String, String> columns(final String table) throws DotDataException {
        final List<Map<String, Object>> rows = new DotConnect().setSQL(
                        "SELECT column_name, data_type, character_maximum_length, is_nullable"
                                + " FROM information_schema.columns WHERE table_name = ? ORDER BY ordinal_position")
                .addParam(table).loadObjectResults();
        final Map<String, String> result = new LinkedHashMap<>();
        for (final Map<String, Object> row : rows) {
            final Object length = row.get("character_maximum_length");
            result.put((String) row.get("column_name"), row.get("data_type")
                    + (length == null ? "" : "(" + length + ")") + " " + row.get("is_nullable"));
        }
        return result;
    }

    /** Lists the objects that do not exist, empty when every one does. */
    private static String missingObjects() throws Exception {
        final StringBuilder missing = new StringBuilder();
        try (Connection connection = DbConnectionFactory.getDataSource().getConnection()) {
            for (final String table : TABLES) {
                if (!new DotDatabaseMetaData().tableExists(connection, table)) {
                    missing.append(table).append(' ');
                }
            }
        }
        if (new DotConnect().setSQL("SELECT relname FROM pg_class WHERE relkind = 'S' AND relname = ?")
                .addParam(SEQUENCE).loadObjectResults().isEmpty()) {
            missing.append(SEQUENCE).append(' ');
        }
        for (final String index : INDEXES) {
            if (new DotConnect().setSQL("SELECT indexname FROM pg_indexes WHERE indexname = ?")
                    .addParam(index).loadObjectResults().isEmpty()) {
                missing.append(index).append(' ');
            }
        }
        final List<String> uniqueDefinition = new DotConnect()
                .setSQL("SELECT indexdef FROM pg_indexes WHERE indexname = 'uq_logging_change_active_profile'")
                .loadObjectResults().stream().map(row -> (String) row.get("indexdef")).collect(Collectors.toList());
        if (!uniqueDefinition.isEmpty() && !(uniqueDefinition.get(0).contains("UNIQUE")
                && uniqueDefinition.get(0).contains("WHERE"))) {
            missing.append("uq_logging_change_active_profile(unique partial) ");
        }
        return missing.toString().trim();
    }

    private static void dropEverything() throws Exception {
        new DotConnect().executeStatement("DROP TABLE IF EXISTS logging_change");
        new DotConnect().executeStatement("DROP TABLE IF EXISTS logging_change_record");
        new DotConnect().executeStatement("DROP TABLE IF EXISTS logging_node_state");
        new DotConnect().executeStatement("DROP SEQUENCE IF EXISTS " + SEQUENCE);
        DbConnectionFactory.commit();
    }
}
