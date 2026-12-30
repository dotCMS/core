package com.dotcms.observability.logging;

import static com.dotcms.observability.logging.TestChanges.level;
import static com.dotcms.observability.logging.TestChanges.plus30;
import static com.dotcms.observability.logging.TestChanges.profile;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.dotcms.observability.logging.TestChanges.MutableClock;
import com.dotcms.observability.logging.TestLog4j.CapturingAppender;
import com.dotcms.observability.logging.TestLog4j.CountingLoggerContext;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.config.DefaultConfiguration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Tests {@link Log4jLogLevelEngine} on a private {@link org.apache.logging.log4j.core.LoggerContext} built in the test,
 * never the global one: package cascade (FR-029, SC-004), exact restore (FR-023), precedence (FR-032), order
 * independence (FR-022), the lifetime rules of this JVM (FR-024, FR-030), configuration reload (FR-024), transient
 * layers from the deprecated event (research.md R-19) and side-effect-free reads (FR-028).
 */
public class Log4jLogLevelEngineTest {

    private static final Instant START = Instant.parse("2026-12-09T14:00:00Z");

    private MutableClock clock;
    private CapturingAppender appender;
    private CountingLoggerContext context;
    private Log4jLogLevelEngine engine;
    private Instant t;

    @Before
    public void setUp() {
        clock = new MutableClock(START);
        appender = new CapturingAppender();
        context = TestLog4j.context(appender);
        engine = new Log4jLogLevelEngine(context, clock);
        clock.advance(Duration.ofSeconds(1));
        t = clock.instant();
    }

    @After
    public void tearDown() {
        context.stop();
    }

    private Level levelOf(final String loggerName) {
        return context.getLogger(loggerName).getLevel();
    }

    /**
     * Given: an existing class logger, and a profile at DEBUG whose first push to the loggers fails.
     * When:  the same changes are reconciled again.
     * Then:  the level is pushed then, although the engine had already recorded it as applied.
     */
    @Test
    public void failedPushToTheLoggers_isRetriedOnTheNextReconcile() {
        context.getLogger("pkg.a.A");
        engine.reconcile(List.of());
        context.failNextUpdate = true;
        final List<LoggingChange> changes = List.of(profile("p1", 1, t, plus30(t), "pkg"));
        try {
            engine.reconcile(changes);
            fail("the failed push should be reported");
        } catch (final IllegalStateException expected) {
            // the reconciler records this as the node's last error
        }
        assertFalse(context.getLogger("pkg.a.A").isDebugEnabled());

        engine.reconcile(changes);

        assertTrue(context.getLogger("pkg.a.A").isDebugEnabled());
    }

    /**
     * Given: a new configuration whose first push, the one that pins the protected loggers, fails.
     * When:  the engine reconciles again with nothing else changed.
     * Then:  the push is made again, so the pins are not left out of the loggers until some level change happens.
     */
    @Test
    public void failedPushOfTheProtectedPins_isRetriedOnTheNextReconcile() {
        context.failNextUpdate = true;
        try {
            engine.reconcile(List.of());
            fail("the failed push should be reported");
        } catch (final IllegalStateException expected) {
            // the reconciler records this as the node's last error
        }
        final int updatesBefore = context.updates;

        engine.reconcile(List.of());

        assertTrue("the pins were pushed again", context.updates > updatesBefore);
    }

    /**
     * Given: a configuration that refuses the edit for a profile, and a push to the loggers that also fails.
     * When:  the profile is reconciled.
     * Then:  the edit's failure is the one thrown, with the push's failure attached as suppressed.
     */
    @Test
    public void failedEditAndFailedPush_throwsTheEditFailureWithThePushSuppressed() {
        context.setConfiguration(new RefusingConfiguration());
        engine.reconcile(List.of());
        context.failNextUpdate = true;
        try {
            engine.reconcile(List.of(profile("p1", 1, t, plus30(t), "pkg")));
            fail("the failed edit should be reported");
        } catch (final IllegalStateException e) {
            assertEquals("edit refused", e.getMessage());
            assertEquals(1, e.getSuppressed().length);
            assertEquals("update failed", e.getSuppressed()[0].getMessage());
        }
    }

    /** A configuration that refuses a new logger configuration for package {@code pkg}. */
    private static final class RefusingConfiguration extends DefaultConfiguration {

        @Override
        public synchronized void addLogger(final String loggerName, final LoggerConfig loggerConfig) {
            if ("pkg".equals(loggerName)) {
                throw new IllegalStateException("edit refused");
            }
            super.addLogger(loggerName, loggerConfig);
        }
    }

    /**
     * Given: a profile holding package {@code pkg} at DEBUG, and one class logger created before the change.
     * When:  the change is reconciled, and another class logger is created afterwards.
     * Then:  classes in three different sub-packages are debug-enabled, the late one included.
     */
    @Test
    public void packageAtDebug_reachesClassesInEverySubPackage() {
        context.getLogger("pkg.a.A");

        engine.reconcile(List.of(profile("p1", 1, t, plus30(t), "pkg")));

        assertTrue(context.getLogger("pkg.a.A").isDebugEnabled());
        assertTrue(context.getLogger("pkg.b.B").isDebugEnabled());
        assertTrue(context.getLogger("pkg.c.d.CreatedLater").isDebugEnabled());
        assertFalse(context.getLogger("other.X").isDebugEnabled());
    }

    /**
     * Given: a name with no configuration of its own.
     * When:  a change holds it and then ends.
     * Then:  the configuration the engine added is gone, and the class inherits again: a later root change reaches it.
     */
    @Test
    public void restore_noOwnConfig_removesTheConfigAndInheritsAgain() {
        engine.reconcile(List.of(profile("p1", 1, t, plus30(t), "pkg.x")));
        assertEquals(Level.DEBUG, levelOf("pkg.x.Foo"));

        engine.reconcile(List.of());

        assertFalse(context.getConfiguration().getLoggers().containsKey("pkg.x"));
        context.getConfiguration().getRootLogger().setLevel(Level.ERROR);
        context.updateLoggers();
        assertEquals(Level.ERROR, levelOf("pkg.x.Foo"));
    }

    /**
     * Given: {@code com.zaxxer.hikari} configured at WARN, not additive.
     * When:  a change holds it at DEBUG and then ends.
     * Then:  it is back at WARN with additivity unchanged.
     */
    @Test
    public void restore_ownExplicitLevel_putsItBack() {
        TestLog4j.declare(context, "com.zaxxer.hikari", Level.WARN, false);

        engine.reconcile(List.of(profile("p1", 1, t, plus30(t), "com.zaxxer.hikari")));
        assertEquals(Level.DEBUG, levelOf("com.zaxxer.hikari.pool.HikariPool"));
        engine.reconcile(List.of());

        final LoggerConfig config = context.getConfiguration().getLoggers().get("com.zaxxer.hikari");
        assertEquals(Level.WARN, config.getExplicitLevel());
        assertFalse(config.isAdditive());
        assertEquals(Level.WARN, levelOf("com.zaxxer.hikari.pool.HikariPool"));
    }

    /**
     * Given: a configuration of {@code pkg.nolevel} with no level of its own.
     * When:  a change holds it and then ends.
     * Then:  the configuration is still there and its own level is null again.
     */
    @Test
    public void restore_ownConfigWithNoLevel_leavesTheLevelNull() {
        TestLog4j.declare(context, "pkg.nolevel", null, true);

        engine.reconcile(List.of(profile("p1", 1, t, plus30(t), "pkg.nolevel")));
        engine.reconcile(List.of());

        final LoggerConfig config = context.getConfiguration().getLoggers().get("pkg.nolevel");
        assertNull(config.getExplicitLevel());
        assertEquals(Level.INFO, levelOf("pkg.nolevel.Foo"));
    }

    /**
     * Example A: profiles P1 (sequence 1) and P2 (sequence 2) both hold X. Ending P1 leaves X at DEBUG; ending P2
     * restores the baseline.
     */
    @Test
    public void precedenceA_twoProfiles_lastOneEndingRestores() {
        final LoggingChange p1 = profile("p1", 1, t, plus30(t), "pkg.x");
        final LoggingChange p2 = profile("p2", 2, t, plus30(t), "pkg.x");

        engine.reconcile(List.of(p1, p2));
        assertEquals(Level.DEBUG, levelOf("pkg.x"));
        engine.reconcile(List.of(p2));
        assertEquals(Level.DEBUG, levelOf("pkg.x"));
        engine.reconcile(List.of());
        assertEquals(Level.INFO, levelOf("pkg.x"));
    }

    /**
     * Example B: P1 holds X and a person then sets X to WARN until restart (sequence 2). X is WARN, and stays WARN when
     * P1 ends.
     */
    @Test
    public void precedenceB_laterPersonChangeStaysWhenProfileEnds() {
        final LoggingChange p1 = profile("p1", 1, t, plus30(t), "pkg.x");
        final LoggingChange warn = level("w", 2, "WARN", t, Optional.empty(), "pkg.x");

        engine.reconcile(List.of(p1, warn));
        assertEquals(Level.WARN, levelOf("pkg.x"));
        engine.reconcile(List.of(warn));
        assertEquals(Level.WARN, levelOf("pkg.x"));
    }

    /**
     * Example C: P1 holds X and a person sets X to TRACE for 15 minutes (sequence 2). When that expires X is DEBUG;
     * when P1 ends X is at its baseline.
     */
    @Test
    public void precedenceC_expiredPersonChangeRevealsTheProfile() {
        final LoggingChange p1 = profile("p1", 1, t, t.plus(Duration.ofMinutes(60)), "pkg.x");
        final LoggingChange trace = level("tr", 2, "TRACE", t, Optional.of(t.plus(Duration.ofMinutes(15))), "pkg.x");

        engine.reconcile(List.of(p1, trace));
        assertEquals(Level.TRACE, levelOf("pkg.x"));

        clock.advance(Duration.ofMinutes(16));
        engine.reconcile(List.of(p1, trace));
        assertEquals(Level.DEBUG, levelOf("pkg.x"));

        engine.reconcile(List.of());
        assertEquals(Level.INFO, levelOf("pkg.x"));
    }

    /**
     * Example D: a person sets X to WARN until restart (sequence 1); P1 (sequence 2) turns on and X is DEBUG; when P1
     * ends X is WARN.
     */
    @Test
    public void precedenceD_laterProfileWinsThenRevealsThePersonChange() {
        final LoggingChange warn = level("w", 1, "WARN", t, Optional.empty(), "pkg.x");
        final LoggingChange p1 = profile("p1", 2, t, plus30(t), "pkg.x");

        engine.reconcile(List.of(warn));
        engine.reconcile(List.of(warn, p1));
        assertEquals(Level.DEBUG, levelOf("pkg.x"));
        engine.reconcile(List.of(warn));
        assertEquals(Level.WARN, levelOf("pkg.x"));
    }

    /**
     * Example E: a person sets class {@code pkg.C} to WARN while P1 holds {@code pkg}. C is WARN and the other classes
     * in {@code pkg} are DEBUG.
     */
    @Test
    public void precedenceE_classChangeBelowAHeldPackage() {
        engine.reconcile(List.of(profile("p1", 1, t, plus30(t), "pkg"),
                level("w", 2, "WARN", t, Optional.empty(), "pkg.C")));

        assertEquals(Level.WARN, levelOf("pkg.C"));
        assertEquals(Level.DEBUG, levelOf("pkg.D"));
    }

    /**
     * Given: two identical contexts that see different histories of active sets ending in the same set.
     * When:  both reach that set.
     * Then:  their configurations and the levels of the touched loggers are the same (FR-022).
     */
    @Test
    public void reconcile_finalStateDoesNotDependOnHistory() {
        final LoggingChange p1 = profile("p1", 1, t, plus30(t), "pkg.x", "pkg.y");
        final LoggingChange p2 = profile("p2", 2, t, plus30(t), "pkg.y");
        final LoggingChange warn = level("w", 3, "WARN", t, Optional.empty(), "pkg.x");

        engine.reconcile(List.of(p1));
        engine.reconcile(List.of(p1, p2, warn));
        engine.reconcile(List.of(p2, warn));

        final CapturingAppender otherAppender = new CapturingAppender();
        final CountingLoggerContext other = TestLog4j.context(otherAppender);
        try {
            final Log4jLogLevelEngine otherEngine = new Log4jLogLevelEngine(other, clock);
            otherEngine.reconcile(List.of(warn));
            otherEngine.reconcile(List.of(p2));
            otherEngine.reconcile(List.of(warn, p2));

            assertEquals(configuredLevels(context), configuredLevels(other));
            for (final String name : List.of("pkg.x", "pkg.y", "pkg.x.A", "pkg.y.B")) {
                assertEquals(name, context.getLogger(name).getLevel(), other.getLogger(name).getLevel());
            }
        } finally {
            other.stop();
        }
    }

    /**
     * Given: a set that has been reconciled.
     * When:  the same set is reconciled again.
     * Then:  {@code updateLoggers()} is not called again and the result says nothing was updated.
     */
    @Test
    public void reconcile_sameSetTwice_doesNotUpdateLoggersAgain() {
        final List<LoggingChange> set = List.of(profile("p1", 1, t, plus30(t), "pkg.x"));
        final ReconcileResult first = engine.reconcile(set);
        final int updates = context.updates;

        final ReconcileResult second = engine.reconcile(set);

        assertTrue(first.loggersUpdated());
        assertFalse(second.loggersUpdated());
        assertEquals(updates, context.updates);
    }

    /**
     * Given: a timed change whose end time has passed by this node's clock, and an until-restart change created
     *        before this engine started, beside a timed change created before the engine started.
     * When:  they are reconciled.
     * Then:  the first is skipped as EXPIRED, the second as PREDATES_NODE_START, and the timed one is applied.
     */
    @Test
    public void reconcile_skipsExpiredAndPreStartUntimedChanges() {
        final Instant beforeStart = START.minus(Duration.ofMinutes(5));
        final LoggingChange expired = level("ex", 1, "DEBUG", beforeStart, Optional.of(START), "pkg.ex");
        final LoggingChange untimed = level("un", 2, "WARN", beforeStart, Optional.empty(), "pkg.un");
        final LoggingChange timed = level("ti", 3, "DEBUG", beforeStart, Optional.of(plus30(START)), "pkg.ti");

        final ReconcileResult result = engine.reconcile(List.of(expired, untimed, timed));

        assertEquals(ReconcileResult.SkipReason.EXPIRED, result.skipped().get("ex"));
        assertEquals(ReconcileResult.SkipReason.PREDATES_NODE_START, result.skipped().get("un"));
        assertEquals(List.of("ti"), result.applied());
        assertEquals(Level.INFO, levelOf("pkg.ex"));
        assertEquals(Level.INFO, levelOf("pkg.un"));
        assertEquals(Level.DEBUG, levelOf("pkg.ti"));
    }

    /**
     * Given: a change holding X, then the configuration replaced by one that sets X to ERROR.
     * When:  the same set is reconciled, and then the change ends.
     * Then:  the reconcile reports a reload and X is DEBUG again; afterwards X is at the new file's ERROR.
     */
    @Test
    public void reload_isDetected_reapplied_andRestoresTheNewFilesState() {
        final List<LoggingChange> set = List.of(profile("p1", 1, t, plus30(t), "pkg.x"));
        engine.reconcile(set);

        context.reconfigure(TestLog4j.configuration(appender, Level.INFO));
        TestLog4j.declare(context, "pkg.x", Level.ERROR, true);
        assertEquals(Level.ERROR, levelOf("pkg.x"));

        final ReconcileResult afterReload = engine.reconcile(set);
        assertTrue(afterReload.reloaded());
        assertEquals(Level.DEBUG, levelOf("pkg.x"));

        engine.reconcile(List.of());
        assertEquals(Level.ERROR, levelOf("pkg.x"));
    }

    /**
     * Given: P1 (sequence 5) holds X when a transient WARN layer for X arrives from the deprecated event.
     * When:  the same set is reconciled, then a later change P2 (sequence 6) holds X, then P2 ends.
     * Then:  the transient layer survives each reconcile, ranks above P1 and below P2.
     */
    @Test
    public void transientLayer_survivesReconcile_andRanksByArrival() {
        final LoggingChange p1 = profile("p1", 5, t, plus30(t), "pkg.x");
        final LoggingChange p2 = profile("p2", 6, t, plus30(t), "pkg.x");
        engine.reconcile(List.of(p1));

        engine.applyTransient(List.of("pkg.x"), "WARN");
        assertEquals(Level.WARN, levelOf("pkg.x"));

        engine.reconcile(List.of(p1));
        assertEquals(Level.WARN, levelOf("pkg.x"));

        engine.reconcile(List.of(p1, p2));
        assertEquals(Level.DEBUG, levelOf("pkg.x"));

        engine.reconcile(List.of(p1));
        assertEquals(Level.WARN, levelOf("pkg.x"));
    }

    /**
     * Given: a configured logger, a profile-held package, a person-held class and an untouched name never logged.
     * When:  their state is read with {@code currentState} and searched with {@code find}.
     * Then:  each source is reported correctly, holders are listed highest sequence first, and no logger was created.
     */
    @Test
    public void currentStateAndFind_reportSources_withoutCreatingLoggers() {
        TestLog4j.declare(context, "com.zaxxer.hikari", Level.WARN, false);
        engine.reconcile(List.of(profile("p1", 1, t, plus30(t), "pkg"), profile("p2", 2, t, plus30(t), "pkg"),
                level("w", 3, "WARN", t, Optional.empty(), "pkg.C")));

        final LoggerState configured = engine.currentState("com.zaxxer.hikari");
        assertEquals(LevelSource.CONFIGURATION, configured.source());
        assertEquals("WARN", configured.effectiveLevel());

        final LoggerState profileHeld = engine.currentState("pkg");
        assertEquals(LevelSource.PROFILE, profileHeld.source());
        assertEquals("DEBUG", profileHeld.effectiveLevel());
        assertEquals(List.of("p2", "p1"), profileHeld.holdingChangeIds());

        final LoggerState personHeld = engine.currentState("pkg.C");
        assertEquals(LevelSource.PERSON, personHeld.source());
        assertEquals("WARN", personHeld.effectiveLevel());

        final LoggerState inherited = engine.currentState("pkg.never.Logged");
        assertEquals(LevelSource.INHERITED, inherited.source());
        assertEquals("DEBUG", inherited.effectiveLevel());
        assertEquals(Optional.of("pkg"), inherited.inheritedFrom());

        final LoggerState root = engine.currentState("");
        assertEquals("INFO", root.effectiveLevel());

        final Set<String> found = engine.find("pkg").stream().map(LoggerState::name).collect(Collectors.toSet());
        assertTrue(found.containsAll(Set.of("pkg", "pkg.C")));

        assertFalse(context.hasLogger("pkg.never.Logged"));
        assertFalse(context.hasLogger("pkg"));
        assertFalse(context.hasLogger("pkg.C"));
        assertFalse(context.hasLogger("com.zaxxer.hikari"));
    }

    /**
     * Given: the root logger, which Log4j names with the empty string.
     * When:  the loggers are searched with {@code ROOT}, or with part of the "Root logger" name it is shown under.
     * Then:  the root logger is found, and a search for another logger does not list it.
     */
    @Test
    public void find_rootLogger_matchesTheNamesItIsShownUnder() {
        TestLog4j.declare(context, "com.zaxxer.hikari", Level.WARN, false);

        assertTrue(namesFound("ROOT").contains(""));
        assertTrue(namesFound("root").contains(""));
        assertTrue(namesFound("Root logger").contains(""));
        assertTrue(namesFound("").contains(""));
        assertEquals(Set.of("com.zaxxer.hikari"), namesFound("hikari"));
    }

    private Set<String> namesFound(final String filter) {
        return engine.find(filter).stream().map(LoggerState::name).collect(Collectors.toSet());
    }

    private static Map<String, Level> configuredLevels(final CountingLoggerContext context) {
        final Map<String, Level> levels = new TreeMap<>();
        context.getConfiguration().getLoggers().forEach((name, config) -> levels.put(name, config.getExplicitLevel()));
        return levels;
    }
}
