package com.dotcms.observability.logging;

import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.cluster.bean.Server;
import com.dotcms.concurrent.DotConcurrentFactory;
import com.dotcms.observability.cluster.RunningNodes;
import com.dotcms.observability.logviewer.LogCapture;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.enterprise.context.ApplicationScoped;
import javax.inject.Inject;

/**
 * Keeps this node's loggers matching the stored logging state. It re-reads the store on every
 * {@link LoggingStateChangedEvent}, every {@code OBSERVABILITY_LOGGING_RECONCILE_SECONDS} (default 30, never more)
 * and after this node's own writes, and hands the active changes to the {@link LogLevelEngine}. Between reads a
 * one-shot timer at the nearest end time ends changes locally, so they end on time even when the database cannot be
 * read. It holds the active changes and a copy of the record of changes, which the REST endpoints serve without a
 * database read, refreshes the running-node list, records the version it applied, ends changes by time and by restart,
 * and runs the retention sweep once a day.
 */
@ApplicationScoped
public class LoggingStateReconciler {

    static final String RECONCILE_SECONDS = "OBSERVABILITY_LOGGING_RECONCILE_SECONDS";
    private static final int MAX_RECONCILE_SECONDS = 30;
    private static final Duration RETENTION_EVERY = Duration.ofHours(24);
    private static final int CAPTURE_WARN_EVERY_MILLIS = 60 * 60 * 1000;

    private final LoggingChangeFactory factory;
    private final LogLevelEngine engine;
    private final RunningNodes runningNodes;
    private final String serverId;
    private final Clock clock;
    private final ScheduledExecutorService scheduler;
    /** Serializes reconciles without holding this object's monitor, which the expiry timer needs, during reads. */
    private final Object reconcileLock = new Object();
    private final LogCapture logCapture;

    private volatile List<LoggingChange> active = List.of();
    private volatile List<LoggingChangeRecord> records = List.of();
    private long recordsVersion = -1;
    private long recordsMaxId = -1;
    private boolean inOutage;
    private boolean applyFailing;
    private Instant lastPurge;
    private ScheduledFuture<?> expiryTimer;
    private Instant expiryAt;

    /** For CDI proxies only. */
    protected LoggingStateReconciler() {
        this(null, null, null, null, null, null, null);
    }

    /**
     * The reconciler of this node, on the shared scheduled executor.
     *
     * @param factory      the logging tables
     * @param engine       this node's level engine
     * @param runningNodes the running-node list to refresh
     */
    @Inject
    public LoggingStateReconciler(final LoggingChangeFactory factory, final LogLevelEngine engine,
            final RunningNodes runningNodes) {
        this(factory, engine, runningNodes, APILocator.getServerAPI().readServerId(), Clock.systemUTC(),
                DotConcurrentFactory.getScheduledThreadPoolExecutor());
    }

    /**
     * @param factory      the logging tables
     * @param engine       the level engine to drive
     * @param runningNodes the running-node list to refresh
     * @param serverId     this node's server id
     * @param clock        the clock end times are compared with
     * @param scheduler    runs the periodic reconcile and the expiry timer
     */
    public LoggingStateReconciler(final LoggingChangeFactory factory, final LogLevelEngine engine,
            final RunningNodes runningNodes, final String serverId, final Clock clock,
            final ScheduledExecutorService scheduler) {
        this(factory, engine, runningNodes, serverId, clock, scheduler, LogCapture.get());
    }

    /**
     * @param factory      the logging tables
     * @param engine       the level engine to drive
     * @param runningNodes the running-node list to refresh
     * @param serverId     this node's server id
     * @param clock        the clock end times are compared with
     * @param scheduler    runs the periodic reconcile and the expiry timer
     * @param logCapture   the Log viewer's capture, checked on every cycle so a configuration reload never leaves it
     *                     detached
     */
    public LoggingStateReconciler(final LoggingChangeFactory factory, final LogLevelEngine engine,
            final RunningNodes runningNodes, final String serverId, final Clock clock,
            final ScheduledExecutorService scheduler, final LogCapture logCapture) {
        this.logCapture = logCapture;
        this.factory = factory;
        this.engine = engine;
        this.runningNodes = runningNodes;
        this.serverId = serverId;
        this.clock = clock;
        this.scheduler = scheduler;
    }

    /**
     * Returns the interval of the periodic reconcile: {@code OBSERVABILITY_LOGGING_RECONCILE_SECONDS}, default 30,
     * lowered to 30 when higher so a node re-applies its state within 60 seconds of a configuration reload.
     *
     * @return the interval in seconds
     */
    static int reconcileIntervalSeconds() {
        return Math.max(1, Math.min(MAX_RECONCILE_SECONDS,
                Config.getIntProperty(RECONCILE_SECONDS, MAX_RECONCILE_SECONDS)));
    }

    /**
     * Applies the stored state once and schedules the periodic reconcile. Called once at start-up.
     */
    public void start() {
        reconcile();
        final int interval = reconcileIntervalSeconds();
        scheduler.scheduleWithFixedDelay(this::reconcile, interval, interval, TimeUnit.SECONDS);
    }

    /**
     * Re-reads the store when another node reports a write. The event's content is not used, so duplicates and any
     * order of arrival end in the state of the store.
     *
     * @param event the event
     */
    public void onEvent(final LoggingStateChangedEvent event) {
        reconcile();
    }

    /**
     * Re-reads the store and applies it. Never throws: when the store cannot be read, the last snapshot is kept, its
     * end times still apply, and one WARN line is logged per outage. It runs on scheduler, event and timer threads, so
     * it closes the thread's database connection when it returns. Reconciles run one at a time. The running-node
     * refresh, the snapshot read, the read of the record of changes, the write of this node's state and the retention
     * sweep all run outside this object's monitor, which the expiry timer needs to end changes on time, so none of
     * them can hold the timer back. Only settling the snapshot and applying it hold the monitor, and they still touch
     * the database: ending a change by time or by restart, and reading a change again by id, as does the timer
     * itself. A database that stops answering there can still delay the timer.
     */
    @CloseDBIfOpened
    public void reconcile() {
        synchronized (reconcileLock) {
            ensureLogCaptureAttached();
            refreshRunningNodes();
            final Optional<LoggingStateSnapshot> snapshot = readSnapshot();
            final Instant now;
            final Optional<String> error;
            synchronized (this) {
                now = clock.instant();
                active = snapshot.isPresent() ? settle(snapshot.get().activeChanges(), now) : live(active, now);
                error = apply();
                scheduleExpiry(now);
            }
            if (snapshot.isPresent()) {
                reloadRecordsIfChanged(snapshot.get(), now);
                upsertNodeState(snapshot.get().maxVersion(), now, error);
                purgeOncePerDay(now);
            }
        }
    }

    /**
     * Makes sure the Log viewer's capture is still attached, the backstop for a configuration reload. A failure is
     * logged at most once an hour and never stops the reconcile.
     */
    private void ensureLogCaptureAttached() {
        try {
            logCapture.ensureAttached();
        } catch (final RuntimeException e) {
            Logger.warnEveryAndDebug(LoggingStateReconciler.class,
                    "Could not check the Log viewer capture: " + e.getMessage(), e, CAPTURE_WARN_EVERY_MILLIS);
        }
    }

    /**
     * Returns the active changes as of the last reconcile, without a database read.
     *
     * @return the changes, by sequence
     */
    public List<LoggingChange> activeChanges() {
        return active;
    }

    /**
     * Returns the record of changes within the retention as of the last reconcile, without a database read.
     *
     * @return the entries, newest first
     */
    public List<LoggingChangeRecord> records() {
        return records;
    }

    /** Ends changes by time and by restart in the store and returns the rest that are still live. */
    private List<LoggingChange> settle(final List<LoggingChange> stored, final Instant now) {
        final List<LoggingChange> kept = new ArrayList<>();
        for (final LoggingChange change : stored) {
            if (expired(change, now)) {
                if (!endByTime(change)) {
                    stillLive(change.id(), now).ifPresent(kept::add);
                }
            } else if (change.endsAt().isEmpty() && noRunningNodeStartedBefore(change.createdAt())) {
                endByRestart(change);
            } else {
                kept.add(change);
            }
        }
        return List.copyOf(kept);
    }

    /**
     * Tells whether every node that may still be running started after the change was made. A node whose heartbeat
     * is stale counts as possibly running, so a long pause on the node that made the change does not end it.
     */
    private boolean noRunningNodeStartedBefore(final Instant createdAt) {
        final List<Server> running = runningNodes.list();
        return !running.isEmpty() && Stream.concat(running.stream(), runningNodes.stale().stream())
                .noneMatch(s -> Instant.ofEpochMilli(s.getStartupTime()).isBefore(createdAt));
    }

    private static boolean expired(final LoggingChange change, final Instant now) {
        return change.endsAt().isPresent() && !change.endsAt().get().isAfter(now);
    }

    private static List<LoggingChange> live(final List<LoggingChange> changes, final Instant now) {
        return changes.stream().filter(c -> !expired(c, now)).collect(Collectors.toUnmodifiableList());
    }

    /**
     * Ends the changes whose end time has passed by this node's clock. Each one is first read again by id, without
     * reading the whole snapshot: a change that was extended while this node did not hear of it stays active with its
     * new end time, and the timer is set again for that time. A change that cannot be read is ended.
     */
    @CloseDBIfOpened
    private synchronized void expireLocally() {
        final Instant now = clock.instant();
        active = active.stream()
                .map(c -> expired(c, now) ? stillLive(c.id(), now) : Optional.of(c))
                .flatMap(Optional::stream)
                .collect(Collectors.toUnmodifiableList());
        apply();
        expiryAt = null;
        scheduleExpiry(now);
    }

    /**
     * Applies the active changes to this node's loggers. The first failure in a run of failures is logged at WARN and
     * the rest at DEBUG, since a failed push stays pending and is tried again on every cycle until it succeeds.
     *
     * @return the failure, when the changes could not be applied
     */
    private Optional<String> apply() {
        try {
            engine.reconcile(active);
            if (applyFailing) {
                Logger.info(LoggingStateReconciler.class, "The logging changes can be applied again.");
            }
            applyFailing = false;
            return Optional.empty();
        } catch (final RuntimeException e) {
            if (applyFailing) {
                Logger.debug(LoggingStateReconciler.class, () -> "Could not apply the logging changes: " + e);
            } else {
                Logger.warn(LoggingStateReconciler.class, "Could not apply the logging changes: " + e, e);
            }
            applyFailing = true;
            return Optional.of(e.toString());
        }
    }

    private void scheduleExpiry(final Instant now) {
        final Optional<Instant> next = active.stream().map(LoggingChange::endsAt).flatMap(Optional::stream)
                .min(Instant::compareTo);
        if (next.equals(Optional.ofNullable(expiryAt))) {
            return;
        }
        if (expiryTimer != null) {
            expiryTimer.cancel(false);
            expiryTimer = null;
        }
        expiryAt = next.orElse(null);
        if (expiryAt != null) {
            final long delay = Math.max(0, Duration.between(now, expiryAt).toMillis());
            expiryTimer = scheduler.schedule(this::expireLocally, delay, TimeUnit.MILLISECONDS);
        }
    }

    private Optional<LoggingStateSnapshot> readSnapshot() {
        try {
            final LoggingStateSnapshot snapshot = factory.readSnapshot();
            if (inOutage) {
                Logger.info(LoggingStateReconciler.class, "The logging state can be read again.");
            }
            inOutage = false;
            return Optional.of(snapshot);
        } catch (final DotDataException | RuntimeException e) {
            if (!inOutage) {
                Logger.warn(LoggingStateReconciler.class, "Could not read the logging state; keeping the last one"
                        + " read until the database answers again: " + e.getMessage());
            }
            inOutage = true;
            return Optional.empty();
        }
    }

    private void reloadRecordsIfChanged(final LoggingStateSnapshot snapshot, final Instant now) {
        if (snapshot.maxVersion() == recordsVersion && snapshot.maxRecordId() == recordsMaxId) {
            return;
        }
        try {
            records = List.copyOf(factory.readRecords(now.minus(LoggingChangeFactoryImpl.retention())));
            recordsVersion = snapshot.maxVersion();
            recordsMaxId = snapshot.maxRecordId();
        } catch (final DotDataException | RuntimeException e) {
            Logger.debug(LoggingStateReconciler.class, () -> "Could not read the record of changes: " + e);
        }
    }

    private void refreshRunningNodes() {
        try {
            runningNodes.refresh();
        } catch (final DotDataException | RuntimeException e) {
            Logger.debug(LoggingStateReconciler.class, () -> "Could not refresh the running nodes: " + e);
        }
    }

    /** Ends a change by time in the store; returns {@code true} when this call ended it. */
    private boolean endByTime(final LoggingChange change) {
        try {
            if (factory.endByTime(change.id(), serverId)) {
                Logger.info(LoggingStateReconciler.class, "Logging change " + change.id() + " ended by time");
                return true;
            }
        } catch (final DotDataException | RuntimeException e) {
            Logger.debug(LoggingStateReconciler.class, () -> "Could not end change " + change.id() + ": " + e);
        }
        return false;
    }

    /**
     * Re-reads a change that could not be ended by time, which happens when another node extended or turned it off
     * after the snapshot was read; returns it when it is still active and its end time is still ahead.
     */
    private Optional<LoggingChange> stillLive(final String changeId, final Instant now) {
        try {
            return factory.find(changeId)
                    .filter(c -> c.status() == ChangeStatus.ACTIVE && !expired(c, now));
        } catch (final DotDataException | RuntimeException e) {
            Logger.debug(LoggingStateReconciler.class, () -> "Could not read change " + changeId + ": " + e);
            return Optional.empty();
        }
    }

    private void endByRestart(final LoggingChange change) {
        try {
            factory.endByRestart(change.id());
            Logger.info(LoggingStateReconciler.class, "Logging change " + change.id()
                    + " ended: every node that held it has restarted");
        } catch (final DotDataException | RuntimeException e) {
            Logger.debug(LoggingStateReconciler.class, () -> "Could not end change " + change.id() + ": " + e);
        }
    }

    private void upsertNodeState(final long version, final Instant now, final Optional<String> error) {
        try {
            factory.upsertNodeState(serverId, version, now, error);
        } catch (final DotDataException | RuntimeException e) {
            Logger.debug(LoggingStateReconciler.class, () -> "Could not store this node's logging state: " + e);
        }
    }

    private void purgeOncePerDay(final Instant now) {
        if (lastPurge != null && now.isBefore(lastPurge.plus(RETENTION_EVERY))) {
            return;
        }
        lastPurge = now;
        try {
            factory.purge(now);
        } catch (final DotDataException | RuntimeException e) {
            Logger.debug(LoggingStateReconciler.class, () -> "Could not purge the logging record: " + e);
        }
    }
}
