package com.dotcms.observability.logging;

import com.dotmarketing.loggers.Log4jUtil;
import java.lang.management.ManagementFactory;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.enterprise.context.ApplicationScoped;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;

/**
 * The {@link LogLevelEngine} over a Log4j {@link LoggerContext}. A level is set by adding or editing a
 * {@link LoggerConfig} named exactly after the target, so a package reaches every class below it, including classes
 * that start logging later. The first time a name is touched its previous state (own configuration or not, and its own
 * level) is kept, and it is put back exactly when no change holds the name any more. Each name holds one layer per
 * change naming it; the layer with the highest sequence wins. A configuration reload is detected by identity: the
 * engine then pins the protected loggers again, recaptures the previous states and re-applies every layer. Each batch
 * of edits ends with one {@code updateLoggers()}.
 */
@ApplicationScoped
public class Log4jLogLevelEngine implements LogLevelEngine {

    private static final Pattern NAME = Pattern.compile("^[A-Za-z_$][\\w$]*(\\.[A-Za-z_$][\\w$]*)*$");
    private static final int MAX_NAME_LENGTH = 512;
    /** What a search for the root logger is matched against; screens show it as "Root logger" and as ROOT. */
    private static final String ROOT_SEARCH_NAME = "root logger";

    private final LoggerContext context;
    private final Clock clock;
    private final Instant startedAt;

    private Configuration configuration;
    private final Map<String, Baseline> baselines = new HashMap<>();
    private final Map<String, Level> applied = new HashMap<>();
    /** True while an edit to the configuration has not yet reached the loggers through {@code updateLoggers()}. */
    private boolean needsUpdate;
    private final List<Layer> transientLayers = new ArrayList<>();
    private List<LoggingChange> current = List.of();
    private long highestSequence;
    private int transientCount;

    /**
     * The engine of this node, over the dotCMS logger context; changes created before the JVM started count as
     * predating this node.
     */
    public Log4jLogLevelEngine() {
        this(Log4jUtil.getLoggerContext(), Clock.systemUTC(),
                Instant.ofEpochMilli(ManagementFactory.getRuntimeMXBean().getStartTime()));
    }

    /**
     * An engine over the given context that counts as started now, by the given clock.
     *
     * @param context the logger context to change
     * @param clock   the clock end times are compared with
     */
    public Log4jLogLevelEngine(final LoggerContext context, final Clock clock) {
        this(context, clock, clock.instant());
    }

    private Log4jLogLevelEngine(final LoggerContext context, final Clock clock, final Instant startedAt) {
        this.context = context;
        this.clock = clock;
        this.startedAt = startedAt;
    }

    /** {@inheritDoc} */
    @Override
    public synchronized ReconcileResult reconcile(final Collection<LoggingChange> active) {
        final boolean reloaded = syncConfiguration();
        final Instant now = clock.instant();
        final ImmutableReconcileResult.Builder result = ImmutableReconcileResult.builder().reloaded(reloaded);
        final List<LoggingChange> live = new ArrayList<>();
        for (final LoggingChange change : sortedBySequence(active)) {
            highestSequence = Math.max(highestSequence, change.sequence());
            if (change.endsAt().isPresent() && !change.endsAt().get().isAfter(now)) {
                result.putSkipped(change.id(), ReconcileResult.SkipReason.EXPIRED);
            } else if (change.endsAt().isEmpty() && change.createdAt().isBefore(startedAt)) {
                result.putSkipped(change.id(), ReconcileResult.SkipReason.PREDATES_NODE_START);
            } else if (change.names().stream().anyMatch(ProtectedLoggers::isProtected)) {
                result.putSkipped(change.id(), ReconcileResult.SkipReason.PROTECTED);
            } else {
                live.add(change);
                result.addApplied(change.id());
            }
        }
        current = List.copyOf(live);
        final boolean updated = applyLayers() || reloaded;
        return result.loggersUpdated(updated).build();
    }

    /** {@inheritDoc} */
    @Override
    public synchronized void applyTransient(final Collection<String> names, final String level) {
        syncConfiguration();
        for (final String name : names) {
            final String normalized = normalize(name);
            if (!ProtectedLoggers.isProtected(normalized)) {
                transientLayers.add(new Layer(normalized, null, highestSequence, ++transientCount, Level.toLevel(level),
                        LevelSource.PERSON));
            }
        }
        applyLayers();
    }

    /** {@inheritDoc} */
    @Override
    public synchronized LoggerState currentState(final String name) {
        return currentState(name, layers());
    }

    /**
     * Returns the state of one logger with the layers already built, so a listing builds them once.
     *
     * @param name   the logger name; {@code ROOT} or the empty string is the root logger
     * @param layers the layers of every touched name
     * @return its state
     */
    private LoggerState currentState(final String name, final Map<String, List<Layer>> layers) {
        final String normalized = normalize(name);
        final Configuration config = context.getConfiguration();
        final LoggerConfig own = ownConfig(config, normalized);
        final LoggerConfig nearest = normalized.isEmpty() ? config.getRootLogger() : config.getLoggerConfig(normalized);
        final List<Layer> stack = layers.getOrDefault(normalized, List.of());
        final LevelSource source = stack.isEmpty()
                ? (own != null ? LevelSource.CONFIGURATION : LevelSource.INHERITED)
                : stack.get(0).source;
        return ImmutableLoggerState.builder()
                .name(normalized)
                .effectiveLevel(nearest.getLevel().name())
                .ownLevel(Optional.ofNullable(own).map(LoggerConfig::getExplicitLevel).map(Level::name))
                .source(source)
                .inheritedFrom(own == null ? Optional.of(nearest.getName()) : Optional.empty())
                .holdingChangeIds(stack.stream().map(l -> l.changeId).filter(id -> id != null)
                        .collect(Collectors.toList()))
                .isProtected(ProtectedLoggers.isProtected(normalized))
                .build();
    }

    /** {@inheritDoc} */
    @Override
    public synchronized List<LoggerState> find(final String filter) {
        final String part = filter == null ? "" : filter.toLowerCase(Locale.ROOT);
        final Set<String> names = new TreeSet<>();
        context.getLoggers().forEach(logger -> names.add(logger.getName()));
        names.addAll(context.getConfiguration().getLoggers().keySet());
        final Map<String, List<Layer>> layers = layers();
        names.addAll(layers.keySet());
        return names.stream().filter(n -> searchName(n).contains(part))
                .map(n -> currentState(n, layers)).collect(Collectors.toList());
    }

    /**
     * Returns the text a filter is matched against: the lower-case logger name, or for the root logger, whose stored
     * name is empty, the name it is shown under. That name starts with {@link #ROOT}, so both forms find it.
     *
     * @param name the logger name as stored
     * @return the lower-case text to search in
     */
    private static String searchName(final String name) {
        return name.isEmpty() ? ROOT_SEARCH_NAME : name.toLowerCase(Locale.ROOT);
    }

    /** {@inheritDoc} */
    @Override
    public LevelCheck check(final String name, final String level) {
        final ImmutableLevelCheck.Builder check = ImmutableLevelCheck.builder();
        final String normalized = name == null ? null : normalize(name);
        final boolean validLevel = LogLevelEngine.isValidLevel(level);
        if (normalized == null || (!normalized.isEmpty()
                && (normalized.length() > MAX_NAME_LENGTH || !NAME.matcher(normalized).matches()))) {
            check.refusal(LevelCheck.Refusal.INVALID_NAME);
        } else if (ProtectedLoggers.isProtected(normalized)) {
            check.refusal(LevelCheck.Refusal.PROTECTED);
        } else if (!validLevel) {
            check.refusal(LevelCheck.Refusal.INVALID_LEVEL);
        }
        if (normalized != null && normalized.isEmpty()) {
            check.addWarnings(LevelCheck.Warning.ROOT_LOGGER);
        }
        if ("TRACE".equals(level) || "ALL".equals(level)) {
            check.addWarnings(LevelCheck.Warning.VERY_DETAILED_LEVEL);
        }
        final boolean detailed = validLevel && Level.toLevel(level).intLevel() > Level.INFO.intLevel();
        return check.requiresDuration(detailed).untilRestart(validLevel && !detailed).build();
    }

    /**
     * Returns the stored name of a requested one: {@code ROOT} is the root logger, stored as the empty string.
     *
     * @param name the requested name
     * @return the name as stored
     */
    static String normalize(final String name) {
        return ROOT.equals(name) ? "" : name;
    }

    /**
     * Notices a replaced configuration. On the first call and after a reload it forgets the previous states and the
     * applied levels, which the new configuration no longer carries, and pins the protected loggers: each gets its own
     * configuration at the level it has now, including one the configuration names without a level. The
     * configuration counts as seen only after the push succeeds; when it fails, the exception reaches the caller and
     * the next call pins and pushes again.
     *
     * @return {@code true} when the configuration was replaced since the last call
     */
    private boolean syncConfiguration() {
        final Configuration latest = context.getConfiguration();
        if (latest == configuration) {
            return false;
        }
        final boolean reloaded = configuration != null;
        baselines.clear();
        applied.clear();
        for (final String name : ProtectedLoggers.names()) {
            final LoggerConfig existing = latest.getLoggers().get(name);
            if (existing == null) {
                latest.addLogger(name, new LoggerConfig(name, latest.getLoggerConfig(name).getLevel(), true));
            } else if (existing.getExplicitLevel() == null) {
                existing.setLevel(existing.getLevel());
            }
        }
        context.updateLoggers();
        // Recorded as seen only once the pins are pushed, so a failed push is tried again on the next call.
        configuration = latest;
        return reloaded;
    }

    /**
     * Brings every touched name to the level of its top layer and restores the names no layer holds any more.
     * <p>
     * The edits reach the loggers through one {@code updateLoggers()} call at the end, made even when a later edit
     * fails. If that call fails too, the edits stay pending and the next call pushes them, although they are
     * already recorded as applied. When both an edit and that call fail, the edit's failure is thrown with the
     * call's failure attached as suppressed.
     *
     * @return {@code true} when anything was changed or pushed, in which case the loggers were updated once
     */
    private boolean applyLayers() {
        final Map<String, Level> desired = new HashMap<>();
        layers().forEach((name, stack) -> desired.put(name, stack.get(0).level));
        boolean pushed = false;
        RuntimeException failure = null;
        try {
            for (final Map.Entry<String, Level> entry : desired.entrySet()) {
                if (entry.getValue() != applied.get(entry.getKey())) {
                    needsUpdate = true;
                    setLevel(entry.getKey(), entry.getValue());
                    applied.put(entry.getKey(), entry.getValue());
                }
            }
            for (final String name : new ArrayList<>(applied.keySet())) {
                if (!desired.containsKey(name)) {
                    needsUpdate = true;
                    restore(name);
                    applied.remove(name);
                }
            }
        } catch (final RuntimeException e) {
            failure = e;
            throw e;
        } finally {
            if (needsUpdate) {
                try {
                    context.updateLoggers();
                    needsUpdate = false;
                    pushed = true;
                } catch (final RuntimeException e) {
                    // A failed edit stays the reported error; the failed push is attached to it and stays pending.
                    if (failure == null) {
                        throw e;
                    }
                    failure.addSuppressed(e);
                }
            }
        }
        return pushed;
    }

    /** Returns the layers per name, highest first, from the live changes and the transient layers. */
    private Map<String, List<Layer>> layers() {
        final Map<String, List<Layer>> layers = new HashMap<>();
        for (final LoggingChange change : current) {
            final LevelSource source = change.kind() == ChangeKind.PROFILE ? LevelSource.PROFILE : LevelSource.PERSON;
            for (final String name : change.names()) {
                layers.computeIfAbsent(name, n -> new ArrayList<>()).add(
                        new Layer(name, change.id(), change.sequence(), 0, Level.toLevel(change.level()), source));
            }
        }
        transientLayers.forEach(layer -> layers.computeIfAbsent(layer.name, n -> new ArrayList<>()).add(layer));
        final Comparator<Layer> highestFirst = Comparator.<Layer>comparingLong(l -> l.sequence)
                .thenComparingInt(l -> l.arrival).reversed();
        layers.values().forEach(stack -> stack.sort(highestFirst));
        return layers;
    }

    private void setLevel(final String name, final Level level) {
        LoggerConfig config = ownConfig(configuration, name);
        baselines.computeIfAbsent(name, n -> new Baseline(ownConfig(configuration, n)));
        if (config == null) {
            config = new LoggerConfig(name, level, true);
            configuration.addLogger(name, config);
        }
        config.setLevel(level);
    }

    private void restore(final String name) {
        final Baseline baseline = baselines.remove(name);
        final LoggerConfig config = ownConfig(configuration, name);
        if (baseline == null || config == null) {
            return;
        }
        if (baseline.hadOwnConfig) {
            config.setLevel(baseline.explicitLevel);
        } else {
            configuration.removeLogger(name);
        }
    }

    private static LoggerConfig ownConfig(final Configuration config, final String name) {
        return name.isEmpty() ? config.getRootLogger() : config.getLoggers().get(name);
    }

    private static List<LoggingChange> sortedBySequence(final Collection<LoggingChange> changes) {
        return changes.stream().sorted(Comparator.comparingLong(LoggingChange::sequence)).collect(Collectors.toList());
    }

    /** The state a name had before the engine first touched it. */
    private static final class Baseline {
        private final boolean hadOwnConfig;
        private final Level explicitLevel;

        private Baseline(final LoggerConfig config) {
            this.hadOwnConfig = config != null;
            this.explicitLevel = config == null ? null : config.getExplicitLevel();
        }
    }

    /** One change's level on one name; {@code changeId} is null for a transient layer. */
    private static final class Layer {
        private final String name;
        private final String changeId;
        private final long sequence;
        private final int arrival;
        private final Level level;
        private final LevelSource source;

        private Layer(final String name, final String changeId, final long sequence, final int arrival,
                final Level level, final LevelSource source) {
            this.name = name;
            this.changeId = changeId;
            this.sequence = sequence;
            this.arrival = arrival;
            this.level = level;
            this.source = source;
        }
    }
}
