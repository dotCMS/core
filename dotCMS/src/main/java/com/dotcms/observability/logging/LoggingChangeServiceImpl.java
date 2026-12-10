package com.dotcms.observability.logging;

import com.dotcms.api.system.event.Payload;
import com.dotcms.api.system.event.SystemEventType;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.db.DbConnectionFactory;
import com.dotmarketing.db.HibernateUtil;
import com.dotmarketing.db.LocalTransaction;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotHibernateException;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UUIDGenerator;
import com.liferay.portal.model.User;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import javax.enterprise.context.ApplicationScoped;
import javax.inject.Inject;

/**
 * The {@link LoggingChangeService} of this node.
 */
@ApplicationScoped
public class LoggingChangeServiceImpl implements LoggingChangeService {

    private final LoggingChangeFactory factory;
    private final LogLevelEngine engine;
    private final LoggingStateReconciler reconciler;
    private final ConfirmationCollector collector;
    private final LogProfileCatalog catalog;
    private final LoggingChangeAuditSink auditSink;

    /** For CDI proxies only. */
    protected LoggingChangeServiceImpl() {
        this(null, null, null, null, null, null);
    }

    /**
     * @param factory    the logging tables
     * @param engine     this node's level engine, for validation and notes
     * @param reconciler applies a write on this node right after it commits
     * @param collector  waits for the running nodes to confirm
     * @param catalog    the shipped profiles
     * @param auditSink  receives each committed record entry
     */
    @Inject
    public LoggingChangeServiceImpl(final LoggingChangeFactory factory, final LogLevelEngine engine,
            final LoggingStateReconciler reconciler, final ConfirmationCollector collector,
            final LogProfileCatalog catalog, final LoggingChangeAuditSink auditSink) {
        this.factory = factory;
        this.engine = engine;
        this.reconciler = reconciler;
        this.collector = collector;
        this.catalog = catalog;
        this.auditSink = auditSink;
    }

    /** {@inheritDoc} */
    @Override
    public LoggingChangeResult turnOnProfile(final String profileId, final Optional<Integer> durationMinutes,
            final User user) {
        final LogProfile profile = catalog.find(profileId).orElseThrow(() -> new LoggingChangeException(
                LoggingChangeError.UNKNOWN_PROFILE, "No log profile " + profileId, null, profileId));
        final int minutes = durationMinutes.orElse(DEFAULT_DURATION_MINUTES);
        checkDuration(minutes);
        final LoggingChange change = write(user, "turn on profile " + profileId, now -> {
            Optional<LoggingChange> active = factory.findActiveProfile(profileId);
            // A change past its end time that no reconcile has ended yet is ended here, so the profile can be turned on.
            if (active.isPresent() && active.get().endsAt().filter(end -> !end.isAfter(now)).isPresent()
                    && factory.endByTime(active.get().id(), APILocator.getServerAPI().readServerId())) {
                active = Optional.empty();
            }
            if (active.isPresent()) {
                throw new LoggingChangeException(LoggingChangeError.PROFILE_ALREADY_ACTIVE,
                        "Profile " + profileId + " is already on", active.get());
            }
            final long version = factory.nextVersion();
            final LoggingChange created = newChange(version, ChangeKind.PROFILE, Optional.of(profileId),
                    profile.names(), "DEBUG", ChangeOrigin.PORTLET, user, now, Optional.of(now.plus(
                            Duration.ofMinutes(minutes))));
            factory.insert(created);
            return new Written(created, record(created, RecordAction.TURNED_ON, user, created.origin(), now,
                    Optional.empty()));
        });
        return confirmed(change, List.of());
    }

    /** {@inheritDoc} */
    @Override
    public LoggingChangeResult setLevel(final List<String> names, final String requestedLevel,
            final Optional<Integer> durationMinutes, final ChangeOrigin origin, final User user) {
        final String level = requestedLevel == null ? null : requestedLevel.trim().toUpperCase(Locale.ROOT);
        final List<String> stored = checkNames(names, level);
        final LevelCheck check = engine.check(stored.get(0), level);
        Optional<Integer> minutes = durationMinutes;
        if (origin == ChangeOrigin.PORTLET && check.untilRestart() && minutes.isPresent()) {
            throw new LoggingChangeException(LoggingChangeError.DURATION_NOT_ALLOWED,
                    "A duration cannot be set for " + level);
        }
        if (origin == ChangeOrigin.PORTLET && check.requiresDuration() && minutes.isEmpty()) {
            minutes = Optional.of(DEFAULT_DURATION_MINUTES);
        }
        minutes.ifPresent(LoggingChangeServiceImpl::checkDuration);
        final List<LoggingChangeNote> notes = notes(stored, minutes.isEmpty());
        final Optional<Integer> duration = minutes;
        final LoggingChange change = write(user, "set " + stored + " to " + level, now -> {
            final long version = factory.nextVersion();
            final LoggingChange created = newChange(version, ChangeKind.LEVEL, Optional.empty(), stored, level, origin,
                    user, now, duration.map(m -> now.plus(Duration.ofMinutes(m))));
            factory.insert(created);
            return new Written(created, record(created, RecordAction.LEVEL_SET, user, origin, now, Optional.empty()));
        });
        return confirmed(change, notes);
    }

    /** {@inheritDoc} */
    @Override
    public LoggingChangeResult extend(final String changeId, final int minutes, final User user) {
        checkDuration(minutes);
        final LoggingChange change = write(user, "extend " + changeId + " by " + minutes + " minutes", now -> {
            final LoggingChange current = activeChange(changeId, now);
            final Instant oldEndsAt = current.endsAt().orElseThrow(() -> new LoggingChangeException(
                    LoggingChangeError.NOT_EXTENDABLE, "Change " + changeId + " lasts until restart"));
            final Instant newEndsAt = oldEndsAt.plus(Duration.ofMinutes(minutes));
            if (newEndsAt.isAfter(current.latestAllowedEndsAt())) {
                throw new LoggingChangeException(LoggingChangeError.END_TIME_BEYOND_MAXIMUM,
                        "The end may not be later than " + current.latestAllowedEndsAt(), current,
                        current.latestAllowedEndsAt().toString());
            }
            final LoggingChange extended = ImmutableLoggingChange.copyOf(current).withEndsAt(newEndsAt)
                    .withVersion(factory.nextVersion());
            factory.update(extended);
            return new Written(extended, record(extended, RecordAction.EXTENDED, user, extended.origin(), now,
                    Optional.of(oldEndsAt)));
        });
        return confirmed(change, List.of());
    }

    /** {@inheritDoc} */
    @Override
    public LoggingChangeResult turnOff(final String changeId, final User user) {
        final LoggingChange change = write(user, "turn off " + changeId, now -> {
            final LoggingChange current = factory.find(changeId).orElseThrow(() -> notFound(changeId));
            if (current.status() != ChangeStatus.ACTIVE) {
                throw notActive(current);
            }
            final LoggingChange off = ImmutableLoggingChange.copyOf(current).withStatus(ChangeStatus.TURNED_OFF)
                    .withEndedAt(now).withEndedBy(user.getUserId()).withEndedByName(user.getFullName())
                    .withVersion(factory.nextVersion());
            factory.update(off);
            final RecordAction action = off.kind() == ChangeKind.PROFILE
                    ? RecordAction.TURNED_OFF : RecordAction.LEVEL_REVERTED;
            return new Written(off, record(off, action, user, off.origin(), now, Optional.empty()));
        });
        return confirmed(change, List.of());
    }

    /** {@inheritDoc} */
    @Override
    public Optional<LoggingChange> find(final String changeId) {
        try {
            return factory.find(changeId);
        } catch (final DotDataException e) {
            throw new DotRuntimeException(e);
        }
    }

    /** {@inheritDoc} */
    @Override
    public Confirmation confirmation(final LoggingChange change) {
        return collector.current(change.id(), change.version());
    }

    /**
     * Hands record entries to the audit sink once the transaction that wrote them has committed. The hand-off is an
     * ordinary commit listener, so it runs on another thread when asynchronous listeners are on; every sink failure
     * is caught and logged and never reaches the change.
     *
     * @param sink    the sink
     * @param entries the entries written in the transaction
     */
    static void notifyAuditSinkAfterCommit(final LoggingChangeAuditSink sink, final List<LoggingChangeRecord> entries) {
        final List<LoggingChangeRecord> copy = List.copyOf(entries);
        try {
            HibernateUtil.addCommitListener(() -> {
                for (final LoggingChangeRecord entry : copy) {
                    try {
                        sink.recorded(entry);
                    } catch (final RuntimeException e) {
                        Logger.warn(LoggingChangeServiceImpl.class, "The audit sink failed on logging record entry "
                                + entry.id() + ": " + e, e);
                    }
                }
            });
        } catch (final DotHibernateException e) {
            Logger.warn(LoggingChangeServiceImpl.class, "Could not register the audit hand-off of logging record"
                    + " entries: " + e.getMessage(), e);
        }
    }

    /** The work of one write inside the locked transaction. */
    @FunctionalInterface
    private interface WriteWork {
        Written run(Instant now) throws DotDataException;
    }

    /** The change and record entry a write stored. */
    private static final class Written {
        private final LoggingChange change;
        private final LoggingChangeRecord record;

        private Written(final LoggingChange change, final LoggingChangeRecord record) {
            this.change = change;
            this.record = record;
        }
    }

    /**
     * Runs one write in a transaction under the advisory lock, stores its record entry, prompts the other nodes,
     * registers the audit hand-off and applies the result on this node. Logs one INFO line naming the change, the
     * user and the result.
     * <p>
     * The result is applied through a synchronous commit listener. When the caller has a transaction open, the write
     * joins it, and the reconcile runs on this thread right after that transaction commits; a rollback discards it,
     * so nothing is applied. When no transaction is open, the write has already committed and the listener runs at
     * once, before this method returns. In a caller's transaction the confirmations returned with the write are read
     * without waiting, since no node can confirm before the commit.
     */
    private LoggingChange write(final User user, final String what, final WriteWork work) {
        try {
            final LoggingChange change = LocalTransaction.wrapReturn(() -> {
                factory.lock();
                final Written written = work.run(Instant.now().truncatedTo(ChronoUnit.MILLIS));
                final LoggingChangeRecord entry = factory.insertRecord(written.record);
                APILocator.getSystemEventsAPI().push(SystemEventType.CLUSTER_WIDE_EVENT, new Payload(
                        new LoggingStateChangedEvent(written.change.version(),
                                APILocator.getServerAPI().readServerId())));
                notifyAuditSinkAfterCommit(auditSink, List.of(entry));
                return written.change;
            });
            Logger.info(LoggingChangeServiceImpl.class, () -> "Logging change " + change.id() + ": " + what
                    + " by user " + user.getUserId() + ": " + change.status());
            HibernateUtil.addSyncCommitListener(reconciler::reconcile);
            return change;
        } catch (final LoggingChangeException e) {
            Logger.info(LoggingChangeServiceImpl.class, () -> "Logging change refused: " + what + " by user "
                    + user.getUserId() + ": " + e.error());
            throw e;
        } catch (final RuntimeException e) {
            throw e;
        } catch (final Exception e) {
            throw new DotRuntimeException(e);
        }
    }

    /**
     * Builds the result of a write with its confirmations. With no transaction open, the write has committed and
     * this waits for the running nodes to confirm. Inside a caller's open transaction no node can apply the change
     * before the commit, so this reports the confirmations as they stand without waiting, rather than holding the
     * caller's connection and the write lock for the whole confirmation window.
     */
    private LoggingChangeResult confirmed(final LoggingChange change, final List<LoggingChangeNote> notes) {
        final Confirmation confirmation = DbConnectionFactory.inTransaction()
                ? collector.current(change.id(), change.version())
                : collector.collect(change.id(), change.version());
        return ImmutableLoggingChangeResult.builder().change(change).confirmation(confirmation).notes(notes).build();
    }

    private LoggingChange activeChange(final String changeId, final Instant now) throws DotDataException {
        final LoggingChange current = factory.find(changeId).orElseThrow(() -> notFound(changeId));
        if (current.status() != ChangeStatus.ACTIVE
                || current.endsAt().map(end -> !end.isAfter(now)).orElse(false)) {
            throw notActive(current);
        }
        return current;
    }

    private static LoggingChangeException notFound(final String changeId) {
        return new LoggingChangeException(LoggingChangeError.CHANGE_NOT_FOUND, "No logging change " + changeId, null,
                changeId);
    }

    private static LoggingChangeException notActive(final LoggingChange change) {
        return new LoggingChangeException(LoggingChangeError.CHANGE_NOT_ACTIVE,
                "Logging change " + change.id() + " has ended", change);
    }

    /** Splits nothing: trims, drops empty names, maps ROOT to the stored root name and checks each name and level. */
    private List<String> checkNames(final List<String> names, final String level) {
        final Set<String> stored = new LinkedHashSet<>();
        for (final String name : names == null ? List.<String>of() : names) {
            final String trimmed = name == null ? "" : name.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            final LevelCheck check = engine.check(trimmed, level);
            if (check.refusal().isPresent()) {
                throw refusal(check.refusal().get(), trimmed, level);
            }
            stored.add(Log4jLogLevelEngine.normalize(trimmed));
        }
        if (stored.isEmpty()) {
            throw new LoggingChangeException(LoggingChangeError.INVALID_LOGGER_NAME, "No logger name given", null, "");
        }
        return new ArrayList<>(stored);
    }

    private static LoggingChangeException refusal(final LevelCheck.Refusal refusal, final String name,
            final String level) {
        switch (refusal) {
            case PROTECTED:
                return new LoggingChangeException(LoggingChangeError.PROTECTED_LOGGER,
                        "Logger " + name + " is protected", null, name);
            case INVALID_LEVEL:
                return new LoggingChangeException(LoggingChangeError.INVALID_LEVEL, "Invalid level " + level, null,
                        level);
            default:
                return new LoggingChangeException(LoggingChangeError.INVALID_LOGGER_NAME,
                        "Invalid logger name " + name, null, name);
        }
    }

    private static void checkDuration(final int minutes) {
        if (minutes < 1 || minutes > MAX_DURATION_MINUTES) {
            throw new LoggingChangeException(LoggingChangeError.DURATION_OUT_OF_RANGE,
                    "Duration must be between 1 and " + MAX_DURATION_MINUTES + " minutes");
        }
    }

    /** The notes a level change carries: protected loggers left unchanged, held by a profile, until restart. */
    private List<LoggingChangeNote> notes(final List<String> names, final boolean untilRestart) {
        final List<LoggingChangeNote> notes = new ArrayList<>();
        if (names.stream().anyMatch(n -> ProtectedLoggers.names().stream()
                .anyMatch(p -> n.isEmpty() || p.startsWith(n + ".")))) {
            notes.add(LoggingChangeNote.PROTECTED_LEFT_UNCHANGED);
        }
        final Set<String> profileNames = reconciler.activeChanges().stream()
                .filter(c -> c.kind() == ChangeKind.PROFILE).flatMap(c -> c.names().stream())
                .collect(Collectors.toSet());
        if (names.stream().anyMatch(profileNames::contains)) {
            notes.add(LoggingChangeNote.HELD_BY_PROFILE);
        }
        if (untilRestart) {
            notes.add(LoggingChangeNote.UNTIL_RESTART);
        }
        return notes;
    }

    private static LoggingChange newChange(final long version, final ChangeKind kind, final Optional<String> profileId,
            final List<String> names, final String level, final ChangeOrigin origin, final User user,
            final Instant now, final Optional<Instant> endsAt) {
        return ImmutableLoggingChange.builder().id(UUIDGenerator.generateUuid()).sequence(version).version(version)
                .kind(kind).profileId(profileId).names(names).level(level).origin(origin)
                .createdBy(user.getUserId()).createdByName(Optional.ofNullable(user.getFullName()))
                .createdAt(now).endsAt(endsAt).status(ChangeStatus.ACTIVE).build();
    }

    private static LoggingChangeRecord record(final LoggingChange change, final RecordAction action, final User user,
            final ChangeOrigin origin, final Instant now, final Optional<Instant> oldEndsAt) {
        return ImmutableLoggingChangeRecord.builder().id(0).changeId(change.id()).action(action).kind(change.kind())
                .profileId(change.profileId()).names(change.names()).level(change.level())
                .actorId(user.getUserId()).actorName(Optional.ofNullable(user.getFullName())).origin(origin)
                .occurredAt(now).endsAt(change.endsAt()).oldEndsAt(oldEndsAt)
                .serverId(APILocator.getServerAPI().readServerId()).build();
    }
}
