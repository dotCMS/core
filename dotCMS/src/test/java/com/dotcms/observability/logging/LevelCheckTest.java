package com.dotcms.observability.logging;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.dotcms.observability.logging.TestLog4j.CapturingAppender;
import com.dotcms.observability.logging.TestLog4j.CountingLoggerContext;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Tests {@link LogLevelEngine#check(String, String)}: which names and levels a change may use, the warnings shown
 * before confirming, and whether a duration is required (FR-030, FR-036, data-model.md section 1.1).
 */
public class LevelCheckTest {

    private CountingLoggerContext context;
    private LogLevelEngine engine;

    @Before
    public void setUp() {
        context = TestLog4j.context(new CapturingAppender());
        engine = new Log4jLogLevelEngine(context, Clock.systemUTC());
    }

    @After
    public void tearDown() {
        context.stop();
    }

    /**
     * Given: names that match the pattern, the root logger as {@code ROOT} or as the stored empty string, and a name of
     *        exactly 512 characters.
     * When:  each is checked at INFO.
     * Then:  none is refused.
     */
    @Test
    public void validNames_areAccepted() {
        for (final String name : List.of("com.dotcms.content", "a", "_x.$y", "Outer$Inner", "com.dotcms.Foo2",
                "ROOT", "", "a".repeat(512))) {
            assertEquals("[" + name + "]", Optional.empty(), engine.check(name, "INFO").refusal());
        }
    }

    /**
     * Given: names that break the pattern, and one of 513 characters.
     * When:  each is checked.
     * Then:  each is refused as INVALID_NAME.
     */
    @Test
    public void invalidNames_areRefused() {
        for (final String name : List.of("a..b", ".a", "a.", "1abc", "a b", "a-b", "a,b", " a", "a/b", "a".repeat(513))) {
            assertEquals("[" + name + "]", Optional.of(LevelCheck.Refusal.INVALID_NAME),
                    engine.check(name, "INFO").refusal());
        }
    }

    /**
     * Given: the eight levels and a few that are not levels.
     * When:  each is checked on an ordinary name.
     * Then:  the eight are accepted and the rest refused as INVALID_LEVEL.
     */
    @Test
    public void levels_areTheEightLog4jLevels() {
        for (final String level : List.of("OFF", "FATAL", "ERROR", "WARN", "INFO", "DEBUG", "TRACE", "ALL")) {
            assertEquals(level, Optional.empty(), engine.check("com.dotcms", level).refusal());
        }
        for (final String level : List.of("VERBOSE", "", "FINE")) {
            assertEquals("[" + level + "]", Optional.of(LevelCheck.Refusal.INVALID_LEVEL),
                    engine.check("com.dotcms", level).refusal());
        }
    }

    /**
     * Given: the root logger, and the very detailed levels.
     * When:  they are checked.
     * Then:  the root carries ROOT_LOGGER, TRACE and ALL carry VERY_DETAILED_LEVEL, and DEBUG on a package carries none.
     */
    @Test
    public void warnings_rootAndVeryDetailedLevels() {
        assertTrue(engine.check("ROOT", "WARN").warnings().contains(LevelCheck.Warning.ROOT_LOGGER));
        assertTrue(engine.check("", "WARN").warnings().contains(LevelCheck.Warning.ROOT_LOGGER));
        assertEquals(Set.of(LevelCheck.Warning.VERY_DETAILED_LEVEL), engine.check("com.dotcms", "TRACE").warnings());
        assertEquals(Set.of(LevelCheck.Warning.VERY_DETAILED_LEVEL), engine.check("com.dotcms", "ALL").warnings());
        assertEquals(Set.of(), engine.check("com.dotcms", "DEBUG").warnings());
    }

    /**
     * Given: each level.
     * When:  it is checked.
     * Then:  levels more detailed than INFO require a duration; INFO and less detailed last until restart.
     */
    @Test
    public void duration_requiredAboveInfo_untilRestartOtherwise() {
        for (final String level : List.of("DEBUG", "TRACE", "ALL")) {
            final LevelCheck check = engine.check("com.dotcms", level);
            assertTrue(level, check.requiresDuration());
            assertFalse(level, check.untilRestart());
        }
        for (final String level : List.of("OFF", "FATAL", "ERROR", "WARN", "INFO")) {
            final LevelCheck check = engine.check("com.dotcms", level);
            assertFalse(level, check.requiresDuration());
            assertTrue(level, check.untilRestart());
        }
    }

    /**
     * Given: a protected name.
     * When:  it is checked.
     * Then:  it is refused as PROTECTED.
     */
    @Test
    public void protectedName_isRefused() {
        assertEquals(Optional.of(LevelCheck.Refusal.PROTECTED),
                engine.check("com.dotmarketing.util.SecurityLogger", "DEBUG").refusal());
    }
}
