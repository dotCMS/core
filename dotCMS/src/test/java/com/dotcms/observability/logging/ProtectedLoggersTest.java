package com.dotcms.observability.logging;

import static com.dotcms.observability.logging.TestChanges.level;
import static com.dotcms.observability.logging.TestChanges.plus30;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.dotcms.observability.logging.TestChanges.MutableClock;
import com.dotcms.observability.logging.TestLog4j.CapturingAppender;
import com.dotcms.observability.logging.TestLog4j.CountingLoggerContext;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.apache.logging.log4j.Level;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Tests the protected loggers (FR-036, SC-011, research.md R-06): the security, admin and activity lines of
 * {@code com.dotmarketing.util}, and the audit stream's own lines under {@code com.dotcms.audit}, keep reaching the
 * appenders whatever level the root or a parent package is set to, and cannot be changed directly.
 */
public class ProtectedLoggersTest {

    private static final List<String> LINE_LOGGERS = List.of(
            "com.dotmarketing.util.SecurityLogger",
            "com.dotmarketing.util.AdminLogger",
            "com.dotmarketing.util.ActivityLogger");
    private static final String AUDIT_LOGGER = "com.dotcms.audit.delivery.AuditStream";

    private MutableClock clock;
    private CapturingAppender appender;
    private CountingLoggerContext context;
    private Log4jLogLevelEngine engine;
    private Instant t;

    @Before
    public void setUp() {
        clock = new MutableClock(Instant.parse("2026-12-09T14:00:00Z"));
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

    /**
     * Given: the root at WARN, ERROR and OFF in turn, with {@code com.dotmarketing.util}, {@code com.dotmarketing} and
     *        {@code com.dotcms} at OFF.
     * When:  an INFO line is written through each protected line logger, and an ERROR line through the audit stream.
     * Then:  every line reaches the capturing appender on the root.
     */
    @Test
    public void protectedLines_reachTheAppender_whateverTheRootAndParentLevels() {
        for (final String rootLevel : List.of("WARN", "ERROR", "OFF")) {
            appender.events.clear();
            engine.reconcile(List.of(
                    level("root-" + rootLevel, 1, rootLevel, t, Optional.empty(), ""),
                    level("util", 2, "OFF", t, Optional.empty(), "com.dotmarketing.util"),
                    level("dm", 3, "OFF", t, Optional.empty(), "com.dotmarketing"),
                    level("dc", 4, "OFF", t, Optional.empty(), "com.dotcms")));

            for (final String name : LINE_LOGGERS) {
                context.getLogger(name).info("line from " + name);
                assertTrue(name + " with root " + rootLevel, appender.received(name, Level.INFO));
            }
            context.getLogger(AUDIT_LOGGER).error("dropped events");
            assertTrue("audit stream with root " + rootLevel, appender.received(AUDIT_LOGGER, Level.ERROR));
        }
    }

    /**
     * Given: any protected name, a nested class or a child name below one.
     * When:  it is checked for a change.
     * Then:  it is refused as PROTECTED; names that merely start with the same letters are not.
     */
    @Test
    public void check_refusesProtectedNamesAndNamesBelowThem() {
        for (final String name : List.of(
                "com.dotmarketing.util.SecurityLogger", "com.dotmarketing.util.AdminLogger",
                "com.dotmarketing.util.ActivityLogger", "com.dotmarketing.util.SecurityLogger$X",
                "com.dotmarketing.util.SecurityLogger.x", "com.dotcms.audit", "com.dotcms.audit.delivery.AuditStream",
                "com.dotcms.audit$Inner")) {
            assertEquals(name, Optional.of(LevelCheck.Refusal.PROTECTED), engine.check(name, "DEBUG").refusal());
        }
        for (final String name : List.of("com.dotmarketing.util.SecurityLoggerX", "com.dotcms.auditing",
                "com.dotmarketing.util", "com.dotcms")) {
            assertEquals(name, Optional.empty(), engine.check(name, "DEBUG").refusal());
        }
    }

    /**
     * Given: a stored change naming a protected logger beside a change naming an ordinary one.
     * When:  they are reconciled.
     * Then:  the protected one is skipped as PROTECTED and leaves the logger at its configured level; the other applies.
     */
    @Test
    public void reconcile_skipsAChangeNamingAProtectedLogger() {
        final ReconcileResult result = engine.reconcile(List.of(
                level("sec", 1, "OFF", t, Optional.empty(), "com.dotmarketing.util.SecurityLogger"),
                level("ok", 2, "DEBUG", t, Optional.of(plus30(t)), "pkg.ok")));

        assertEquals(ReconcileResult.SkipReason.PROTECTED, result.skipped().get("sec"));
        assertEquals(Level.INFO, context.getLogger("com.dotmarketing.util.SecurityLogger").getLevel());
        assertEquals(Level.DEBUG, context.getLogger("pkg.ok").getLevel());
    }

    /**
     * Given: the transient layer of the deprecated event naming a protected logger.
     * When:  it is applied.
     * Then:  the protected logger is unchanged.
     */
    @Test
    public void applyTransient_leavesProtectedLoggersUnchanged() {
        engine.applyTransient(List.of("com.dotmarketing.util.AdminLogger"), "OFF");

        assertEquals(Level.INFO, context.getLogger("com.dotmarketing.util.AdminLogger").getLevel());
    }

    /**
     * Given: an installation that configures the security logger at DEBUG.
     * When:  the root is set to WARN.
     * Then:  the security logger stays at DEBUG: the pin respects the configured level and never lowers it.
     */
    @Test
    public void protectedLoggerConfiguredAtDebug_staysAtDebug() {
        TestLog4j.declare(context, "com.dotmarketing.util.SecurityLogger", Level.DEBUG, true);
        final Log4jLogLevelEngine fresh = new Log4jLogLevelEngine(context, clock);

        fresh.reconcile(List.of(level("root", 1, "WARN", clock.instant(), Optional.empty(), "")));

        assertEquals(Level.DEBUG, context.getLogger("com.dotmarketing.util.SecurityLogger").getLevel());
    }

    /**
     * Given: an installation whose configuration names the security logger without a level, so it inherits one.
     * When:  the root and {@code com.dotmarketing.util} are set to OFF.
     * Then:  the security line still reaches the appender: the logger is pinned at the level it had.
     */
    @Test
    public void protectedLoggerConfiguredWithoutALevel_isPinned() {
        TestLog4j.declare(context, "com.dotmarketing.util.SecurityLogger", null, true);
        final Log4jLogLevelEngine fresh = new Log4jLogLevelEngine(context, clock);

        fresh.reconcile(List.of(
                level("root", 1, "OFF", clock.instant(), Optional.empty(), ""),
                level("util", 2, "OFF", clock.instant(), Optional.empty(), "com.dotmarketing.util")));

        context.getLogger("com.dotmarketing.util.SecurityLogger").info("still written");
        assertTrue(appender.received("com.dotmarketing.util.SecurityLogger", Level.INFO));
    }

    /**
     * Given: the root set to OFF, then the configuration replaced.
     * When:  the same set is reconciled.
     * Then:  the pins are rebuilt from the new configuration, so the security line still reaches the new appender.
     */
    @Test
    public void pins_areRebuiltOnReload() {
        final List<LoggingChange> set = List.of(level("root", 1, "OFF", t, Optional.empty(), ""));
        engine.reconcile(set);

        final CapturingAppender reloaded = new CapturingAppender();
        context.reconfigure(TestLog4j.configuration(reloaded, Level.INFO));
        engine.reconcile(set);

        context.getLogger("com.dotmarketing.util.SecurityLogger").info("after reload");
        assertTrue(reloaded.received("com.dotmarketing.util.SecurityLogger", Level.INFO));
        context.getLogger("pkg.other").info("not protected");
        assertTrue(reloaded.events.stream().noneMatch(e -> e.getLoggerName().equals("pkg.other")));
    }
}
