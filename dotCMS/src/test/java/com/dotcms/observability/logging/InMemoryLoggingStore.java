package com.dotcms.observability.logging;

import com.dotmarketing.exception.DotDataException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * An in-memory stand-in for the logging tables, shared by several reconciler instances to play several nodes. It
 * implements the reads and the conditional end-by-time update the way the SQL does; the writes of the change service
 * are not needed here and stay abstract.
 *
 * <p>Create it with Mockito so the unneeded methods answer defaults and calls can be verified:
 * {@code mock(InMemoryLoggingStore.class, withSettings().useConstructor(clock).defaultAnswer(CALLS_REAL_METHODS))}.</p>
 */
abstract class InMemoryLoggingStore implements LoggingChangeFactory {

    final Clock clock;
    final Map<String, LoggingChange> changes = new LinkedHashMap<>();
    final List<LoggingChangeRecord> records = new ArrayList<>();
    final Map<String, NodeState> nodeStates = new LinkedHashMap<>();
    long version;
    long recordId;

    InMemoryLoggingStore(final Clock clock) {
        this.clock = clock;
    }

    /** Stores a change as a committed write would, raising the table-wide version to its version. */
    void put(final LoggingChange change) {
        changes.put(change.id(), change);
        version = Math.max(version, change.version());
    }

    /** Adds a record entry with the next id. */
    void addRecord(final String changeId, final RecordAction action) {
        final LoggingChange change = changes.get(changeId);
        records.add(ImmutableLoggingChangeRecord.builder()
                .id(++recordId).changeId(changeId).action(action).kind(change.kind())
                .profileId(change.profileId()).names(change.names()).level(change.level())
                .origin(action == RecordAction.ENDED_BY_TIME ? ChangeOrigin.SYSTEM : change.origin())
                .occurredAt(clock.instant()).endsAt(change.endsAt()).build());
    }

    @Override
    public LoggingStateSnapshot readSnapshot() throws DotDataException {
        return ImmutableLoggingStateSnapshot.builder()
                .activeChanges(changes.values().stream().filter(c -> c.status() == ChangeStatus.ACTIVE)
                        .sorted(Comparator.comparingLong(LoggingChange::sequence)).collect(Collectors.toList()))
                .maxVersion(version).maxRecordId(recordId).build();
    }

    @Override
    public List<LoggingChangeRecord> readRecords(final Instant since) throws DotDataException {
        return records.stream().filter(r -> !r.occurredAt().isBefore(since))
                .sorted(Comparator.comparingLong(LoggingChangeRecord::id).reversed()).collect(Collectors.toList());
    }

    @Override
    public Optional<LoggingChange> find(final String changeId) {
        return Optional.ofNullable(changes.get(changeId));
    }

    @Override
    public boolean endByTime(final String changeId, final String serverId) {
        final LoggingChange change = changes.get(changeId);
        if (change == null || change.status() != ChangeStatus.ACTIVE || change.endsAt().isEmpty()
                || change.endsAt().get().isAfter(clock.instant())) {
            return false;
        }
        changes.put(changeId, ImmutableLoggingChange.copyOf(change).withStatus(ChangeStatus.ENDED_BY_TIME)
                .withEndedAt(clock.instant()));
        addRecord(changeId, RecordAction.ENDED_BY_TIME);
        return true;
    }

    @Override
    public void endByRestart(final String changeId) {
        final LoggingChange change = changes.get(changeId);
        if (change != null && change.status() == ChangeStatus.ACTIVE) {
            changes.put(changeId, ImmutableLoggingChange.copyOf(change).withStatus(ChangeStatus.ENDED_BY_RESTART));
        }
    }

    @Override
    public void upsertNodeState(final String serverId, final long appliedVersion, final Instant appliedAt,
            final Optional<String> lastError) {
        nodeStates.put(serverId, ImmutableNodeState.builder().serverId(serverId).appliedVersion(appliedVersion)
                .appliedAt(appliedAt).lastError(lastError).build());
    }

    @Override
    public List<NodeState> readNodeStates() {
        return new ArrayList<>(nodeStates.values());
    }
}
