package com.dotcms.observability.logging;

import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.db.LocalTransaction;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.Config;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;
import javax.enterprise.context.ApplicationScoped;
import javax.inject.Inject;

/**
 * The PostgreSQL {@link LoggingChangeFactory}, over {@link DotConnect}.
 */
@ApplicationScoped
public class LoggingChangeFactoryImpl implements LoggingChangeFactory {

    static final String RETENTION_DAYS = "OBSERVABILITY_LOGGING_RECORD_RETENTION_DAYS";
    private static final int MINIMUM_RETENTION_DAYS = 30;
    private static final int MAX_ERROR_LENGTH = 1000;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<List<String>> NAMES = new TypeReference<>() { };

    private final LoggingChangeAuditSink auditSink;

    /** For CDI proxies only. */
    protected LoggingChangeFactoryImpl() {
        this(null);
    }

    /**
     * The factory of this node.
     *
     * @param auditSink receives the record entry written when a change ends by time, once its transaction commits
     */
    @Inject
    public LoggingChangeFactoryImpl(final LoggingChangeAuditSink auditSink) {
        this.auditSink = auditSink;
    }

    /** {@inheritDoc} */
    @Override
    public void lock() throws DotDataException {
        new DotConnect().setSQL("SELECT pg_advisory_xact_lock(hashtext('logging_change'))").loadObjectResults();
    }

    /** {@inheritDoc} */
    @Override
    public long nextVersion() throws DotDataException {
        return number(new DotConnect().setSQL("SELECT nextval('logging_change_version_seq') AS v")
                .loadObjectResults().get(0).get("v"));
    }

    /** {@inheritDoc} */
    @Override
    public void insert(final LoggingChange change) throws DotDataException {
        new DotConnect().setSQL("""
                INSERT INTO logging_change (id, kind, profile_id, logger_names, level, status, origin, created_by,
                created_by_name, created_at, ends_at, ended_at, ended_by, ended_by_name, sequence, version, modified_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now())""")
                .addParam(change.id()).addParam(change.kind().name()).addParam(change.profileId().orElse(null))
                .addParam(toJson(change.names())).addParam(change.level()).addParam(change.status().name())
                .addParam(change.origin().name()).addParam(change.createdBy())
                .addParam(change.createdByName().orElse(null)).addParam(Timestamp.from(change.createdAt()))
                .addParam(timestamp(change.endsAt())).addParam(timestamp(change.endedAt()))
                .addParam(change.endedBy().orElse(null)).addParam(change.endedByName().orElse(null))
                .addParam(change.sequence()).addParam(change.version())
                .loadResult();
    }

    /** {@inheritDoc} */
    @Override
    public void update(final LoggingChange change) throws DotDataException {
        new DotConnect().setSQL("""
                UPDATE logging_change SET status = ?, ends_at = ?, ended_at = ?, ended_by = ?, ended_by_name = ?,
                version = ?, modified_at = now() WHERE id = ?""")
                .addParam(change.status().name()).addParam(timestamp(change.endsAt()))
                .addParam(timestamp(change.endedAt())).addParam(change.endedBy().orElse(null))
                .addParam(change.endedByName().orElse(null)).addParam(change.version()).addParam(change.id())
                .loadResult();
    }

    /** {@inheritDoc} */
    @Override
    public LoggingChangeRecord insertRecord(final LoggingChangeRecord entry) throws DotDataException {
        final List<Map<String, Object>> rows = new DotConnect().setSQL("""
                INSERT INTO logging_change_record (change_id, action, kind, profile_id, logger_names, level, actor_id,
                actor_name, origin, occurred_at, ends_at, old_ends_at, server_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""")
                .addParam(entry.changeId()).addParam(entry.action().name()).addParam(entry.kind().name())
                .addParam(entry.profileId().orElse(null)).addParam(toJson(entry.names()))
                .addParam(entry.level().orElse(null)).addParam(entry.actorId().orElse(null))
                .addParam(entry.actorName().orElse(null)).addParam(entry.origin().name())
                .addParam(Timestamp.from(entry.occurredAt())).addParam(timestamp(entry.endsAt()))
                .addParam(timestamp(entry.oldEndsAt())).addParam(entry.serverId().orElse(null))
                .loadObjectResults();
        return ImmutableLoggingChangeRecord.copyOf(entry).withId(number(rows.get(0).get("id")));
    }

    /** {@inheritDoc} */
    @Override
    public Optional<LoggingChange> find(final String changeId) throws DotDataException {
        return new DotConnect().setSQL("""
                SELECT id, kind, profile_id, logger_names, level, status, origin, created_by, created_by_name,
                created_at, ends_at, ended_at, ended_by, ended_by_name, sequence, version
                FROM logging_change WHERE id = ?""")
                .addParam(changeId).loadObjectResults().stream().map(LoggingChangeFactoryImpl::toChange).findFirst();
    }

    /** {@inheritDoc} */
    @Override
    public Optional<LoggingChange> findActiveProfile(final String profileId) throws DotDataException {
        return new DotConnect().setSQL("""
                SELECT id, kind, profile_id, logger_names, level, status, origin, created_by, created_by_name,
                created_at, ends_at, ended_at, ended_by, ended_by_name, sequence, version
                FROM logging_change WHERE kind = 'PROFILE' AND status = 'ACTIVE' AND profile_id = ?""")
                .addParam(profileId).loadObjectResults().stream().map(LoggingChangeFactoryImpl::toChange).findFirst();
    }

    /** {@inheritDoc} */
    @Override
    public LoggingStateSnapshot readSnapshot() throws DotDataException {
        final Map<String, Object> marks = new DotConnect().setSQL("""
                SELECT (SELECT COALESCE(MAX(version), 0) FROM logging_change) AS max_version,
                (SELECT COALESCE(MAX(id), 0) FROM logging_change_record) AS max_record_id""")
                .loadObjectResults().get(0);
        final List<LoggingChange> active = new DotConnect().setSQL("""
                SELECT id, kind, profile_id, logger_names, level, status, origin, created_by, created_by_name,
                created_at, ends_at, ended_at, ended_by, ended_by_name, sequence, version
                FROM logging_change WHERE status = 'ACTIVE' ORDER BY sequence""")
                .loadObjectResults().stream().map(LoggingChangeFactoryImpl::toChange).collect(Collectors.toList());
        return ImmutableLoggingStateSnapshot.builder().activeChanges(active)
                .maxVersion(number(marks.get("max_version"))).maxRecordId(number(marks.get("max_record_id"))).build();
    }

    /** {@inheritDoc} */
    @Override
    public List<LoggingChangeRecord> readRecords(final Instant since) throws DotDataException {
        return new DotConnect().setSQL("""
                SELECT id, change_id, action, kind, profile_id, logger_names, level, actor_id, actor_name, origin,
                occurred_at, ends_at, old_ends_at, server_id
                FROM logging_change_record WHERE occurred_at >= ? ORDER BY id DESC""")
                .addParam(Timestamp.from(since)).loadObjectResults().stream()
                .map(LoggingChangeFactoryImpl::toRecord).collect(Collectors.toList());
    }

    /** {@inheritDoc} */
    @Override
    public boolean endByTime(final String changeId, final String serverId) throws DotDataException {
        return wrap(() -> {
            lock();
            final Optional<LoggingChange> ended = new DotConnect().setSQL("""
                    UPDATE logging_change SET status = 'ENDED_BY_TIME', ended_at = now(), modified_at = now(),
                    version = nextval('logging_change_version_seq')
                    WHERE id = ? AND status = 'ACTIVE' AND ends_at IS NOT NULL AND ends_at <= now()
                    RETURNING id, kind, profile_id, logger_names, level, status, origin, created_by, created_by_name,
                    created_at, ends_at, ended_at, ended_by, ended_by_name, sequence, version""")
                    .addParam(changeId).loadObjectResults().stream().map(LoggingChangeFactoryImpl::toChange)
                    .findFirst();
            if (ended.isEmpty()) {
                return false;
            }
            final LoggingChange change = ended.get();
            final LoggingChangeRecord entry = insertRecord(ImmutableLoggingChangeRecord.builder().id(0)
                    .changeId(changeId).action(RecordAction.ENDED_BY_TIME).kind(change.kind())
                    .profileId(change.profileId()).names(change.names()).level(change.level())
                    .origin(ChangeOrigin.SYSTEM).occurredAt(change.endedAt().orElseThrow()).endsAt(change.endsAt())
                    .serverId(serverId).build());
            LoggingChangeServiceImpl.notifyAuditSinkAfterCommit(auditSink, List.of(entry));
            return true;
        });
    }

    /** {@inheritDoc} */
    @Override
    public void endByRestart(final String changeId) throws DotDataException {
        wrap(() -> {
            lock();
            new DotConnect().executeUpdate("""
                    UPDATE logging_change SET status = 'ENDED_BY_RESTART', ended_at = now(), modified_at = now(),
                    version = nextval('logging_change_version_seq')
                    WHERE id = ? AND status = 'ACTIVE' AND ends_at IS NULL""", changeId);
            return null;
        });
    }

    /** {@inheritDoc} */
    @Override
    public void upsertNodeState(final String serverId, final long appliedVersion, final Instant appliedAt,
            final Optional<String> lastError) throws DotDataException {
        new DotConnect().executeUpdate("""
                        INSERT INTO logging_node_state (server_id, applied_version, applied_at, last_error)
                        VALUES (?, ?, ?, ?) ON CONFLICT (server_id) DO UPDATE SET
                        applied_version = EXCLUDED.applied_version, applied_at = EXCLUDED.applied_at,
                        last_error = EXCLUDED.last_error""",
                serverId, appliedVersion, Timestamp.from(appliedAt),
                lastError.map(e -> e.length() > MAX_ERROR_LENGTH ? e.substring(0, MAX_ERROR_LENGTH) : e)
                        .orElse(null));
    }

    /** {@inheritDoc} */
    @Override
    public List<NodeState> readNodeStates() throws DotDataException {
        return new DotConnect().setSQL("""
                SELECT server_id, applied_version, applied_at, last_error FROM logging_node_state""")
                .loadObjectResults().stream()
                .map(row -> (NodeState) ImmutableNodeState.builder().serverId((String) row.get("server_id"))
                        .appliedVersion(number(row.get("applied_version"))).appliedAt(instant(row.get("applied_at")))
                        .lastError(Optional.ofNullable((String) row.get("last_error"))).build())
                .collect(Collectors.toList());
    }

    /**
     * Returns how long the record of changes is kept: {@code OBSERVABILITY_LOGGING_RECORD_RETENTION_DAYS}, default 30,
     * raised to 30 when lower.
     *
     * @return the retention
     */
    static Duration retention() {
        return Duration.ofDays(Math.max(MINIMUM_RETENTION_DAYS,
                Config.getIntProperty(RETENTION_DAYS, MINIMUM_RETENTION_DAYS)));
    }

    /** {@inheritDoc} */
    @Override
    public void purge(final Instant now) throws DotDataException {
        final Timestamp cutoff = Timestamp.from(now.minus(retention()));
        wrap(() -> {
            new DotConnect().executeUpdate("DELETE FROM logging_change_record WHERE occurred_at < ?", cutoff);
            new DotConnect().executeUpdate("""
                    DELETE FROM logging_change WHERE status <> 'ACTIVE' AND COALESCE(ended_at, modified_at) < ?""",
                    cutoff);
            new DotConnect().executeUpdate("""
                    DELETE FROM logging_node_state
                    WHERE server_id NOT IN (SELECT server_id FROM cluster_server WHERE server_id IS NOT NULL)""");
            return null;
        });
    }

    private static <T> T wrap(final Callable<T> work) throws DotDataException {
        try {
            return LocalTransaction.wrapReturn(work::call);
        } catch (final DotDataException | RuntimeException e) {
            throw e;
        } catch (final Exception e) {
            throw new DotDataException(e.getMessage(), e);
        }
    }

    private static LoggingChange toChange(final Map<String, Object> row) {
        return ImmutableLoggingChange.builder()
                .id((String) row.get("id"))
                .kind(ChangeKind.valueOf((String) row.get("kind")))
                .profileId(Optional.ofNullable((String) row.get("profile_id")))
                .names(fromJson((String) row.get("logger_names")))
                .level((String) row.get("level"))
                .status(ChangeStatus.valueOf((String) row.get("status")))
                .origin(ChangeOrigin.valueOf((String) row.get("origin")))
                .createdBy((String) row.get("created_by"))
                .createdByName(Optional.ofNullable((String) row.get("created_by_name")))
                .createdAt(instant(row.get("created_at")))
                .endsAt(Optional.ofNullable(row.get("ends_at")).map(LoggingChangeFactoryImpl::instant))
                .endedAt(Optional.ofNullable(row.get("ended_at")).map(LoggingChangeFactoryImpl::instant))
                .endedBy(Optional.ofNullable((String) row.get("ended_by")))
                .endedByName(Optional.ofNullable((String) row.get("ended_by_name")))
                .sequence(number(row.get("sequence")))
                .version(number(row.get("version")))
                .build();
    }

    private static LoggingChangeRecord toRecord(final Map<String, Object> row) {
        return ImmutableLoggingChangeRecord.builder()
                .id(number(row.get("id")))
                .changeId((String) row.get("change_id"))
                .action(RecordAction.valueOf((String) row.get("action")))
                .kind(ChangeKind.valueOf((String) row.get("kind")))
                .profileId(Optional.ofNullable((String) row.get("profile_id")))
                .names(fromJson((String) row.get("logger_names")))
                .level(Optional.ofNullable((String) row.get("level")))
                .actorId(Optional.ofNullable((String) row.get("actor_id")))
                .actorName(Optional.ofNullable((String) row.get("actor_name")))
                .origin(ChangeOrigin.valueOf((String) row.get("origin")))
                .occurredAt(instant(row.get("occurred_at")))
                .endsAt(Optional.ofNullable(row.get("ends_at")).map(LoggingChangeFactoryImpl::instant))
                .oldEndsAt(Optional.ofNullable(row.get("old_ends_at")).map(LoggingChangeFactoryImpl::instant))
                .serverId(Optional.ofNullable((String) row.get("server_id")))
                .build();
    }

    private static Timestamp timestamp(final Optional<Instant> instant) {
        return instant.map(Timestamp::from).orElse(null);
    }

    private static Instant instant(final Object value) {
        if (value instanceof OffsetDateTime) {
            return ((OffsetDateTime) value).toInstant();
        }
        return ((Date) value).toInstant();
    }

    private static long number(final Object value) {
        return ((Number) value).longValue();
    }

    private static String toJson(final List<String> names) {
        try {
            return JSON.writeValueAsString(names);
        } catch (final JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> fromJson(final String names) {
        try {
            return JSON.readValue(names, NAMES);
        } catch (final JsonProcessingException e) {
            throw new IllegalStateException("Unreadable logger names: " + names, e);
        }
    }
}
