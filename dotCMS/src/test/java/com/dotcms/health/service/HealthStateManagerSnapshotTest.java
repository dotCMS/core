package com.dotcms.health.service;

import static org.awaitility.Awaitility.await;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.health.api.HealthCheck;
import com.dotcms.health.api.HealthEventManager;
import com.dotcms.health.config.HealthCheckConfig;
import com.dotcms.health.model.HealthCheckFailureWindow;
import com.dotcms.health.model.HealthCheckResult;
import com.dotcms.health.model.HealthSnapshot;
import com.dotcms.health.model.HealthStatus;
import com.dotcms.health.util.HealthCheckBase;
import com.dotcms.shutdown.ShutdownCoordinator;
import com.dotmarketing.util.Config;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

/**
 * The side-effect-free snapshot the portlet reads, and the single-flight re-run behind
 * {@code POST /api/v1/observability/health/rerun} (FR-009, FR-014, research R-21 and R-24).
 *
 * <p>The snapshot must not re-evaluate tolerance, because that updates the failure window that
 * decides when a check escalates to Down, and must not start a check, so that a portlet polling
 * every 30 seconds cannot change the node's health. The re-run must finish only once every
 * check's result or timeout is recorded, and two callers must share one run.</p>
 */
public class HealthStateManagerSnapshotTest {

    private static final String[] TOUCHED_PROPERTIES = {
            "health.check.slow.framework-timeout-ms",
            "health.check.queued.framework-timeout-ms",
            "health.check.starved.framework-timeout-ms",
            "health.check.scheduled.framework-timeout-ms",
            "health.check.holder-0.framework-timeout-ms",
            "health.check.holder-1.framework-timeout-ms",
            "health.check.holder-2.framework-timeout-ms",
            "health.check.holder-3.framework-timeout-ms",
            "health.check.holder-4.framework-timeout-ms",
            "health.check.event-driven-check.event-driven.enabled"
    };

    private final Map<String, String> previous = new HashMap<>();
    private final CountDownLatch release = new CountDownLatch(1);
    private HealthStateManager healthStateManager;

    @Before
    public void setUp() {
        for (final String key : TOUCHED_PROPERTIES) {
            previous.put(key, Config.getStringProperty(key, null));
        }
        healthStateManager = new HealthStateManager();
    }

    @After
    public void tearDown() {
        release.countDown();
        healthStateManager.shutdown();
        previous.forEach(Config::setProperty);
    }

    /**
     * Given Scenario: a failing check whose failure has been recorded in its failure window.
     * Expected Result: taking the snapshot many times leaves the failure window exactly as it was,
     * because the snapshot never calls the tolerance manager.
     */
    @Test
    public void testSnapshot_WhenCheckIsFailing_ShouldLeaveFailureWindowUnchanged() {
        healthStateManager.registerHealthCheck(new ScriptedCheck("failing", false));
        await().atMost(Duration.ofSeconds(5))
                .until(() -> healthStateManager.getHealthCheckResult("failing").isPresent());
        // A new manager is in its startup phase, where tolerance is skipped and no window exists.
        // Record the failure as the operational phase would, so there is a window to protect.
        healthStateManager.getToleranceManager().evaluateWithTolerance(
                healthStateManager.getHealthCheckResult("failing").get(), false, false);
        assertTrue(healthStateManager.getToleranceManager().getFailureWindow("failing") != null);
        final HealthCheckFailureWindow before =
                healthStateManager.getToleranceManager().getFailureWindow("failing");
        final int windowsBefore = healthStateManager.getToleranceManager().getFailureWindowCount();

        for (int i = 0; i < 5; i++) {
            healthStateManager.snapshot();
        }

        assertSame(before, healthStateManager.getToleranceManager().getFailureWindow("failing"));
        assertEquals(windowsBefore, healthStateManager.getToleranceManager().getFailureWindowCount());
    }

    /**
     * Given Scenario: a check that has run.
     * Expected Result: the snapshot holds the stored result as it is, already processed.
     */
    @Test
    public void testSnapshot_WhenCheckHasRun_ShouldHoldStoredResult() {
        healthStateManager.registerHealthCheck(new ScriptedCheck("passing", true));
        await().atMost(Duration.ofSeconds(5))
                .until(() -> healthStateManager.getHealthCheckResult("passing").isPresent());

        final HealthSnapshot snapshot = healthStateManager.snapshot();

        assertEquals(healthStateManager.getHealthCheckResult("passing").get(),
                snapshot.results().get("passing"));
        assertFalse(snapshot.notRun().contains("passing"));
        assertTrue(snapshot.settings().containsKey("passing"));
    }

    /**
     * Given Scenario: a check whose first run is still in progress, so it has no result yet.
     * Expected Result: the snapshot marks it as not run, lists its settings, and starts no
     * further run of it.
     */
    @Test
    public void testSnapshot_WhenCheckHasNotRun_ShouldMarkItAndStartNothing() {
        final ScriptedCheck blocked = new ScriptedCheck("blocked", true);
        blocked.gate.set(release);
        healthStateManager.registerHealthCheck(blocked);
        await().atMost(Duration.ofSeconds(5)).until(() -> blocked.calls.get() == 1);

        HealthSnapshot snapshot = null;
        for (int i = 0; i < 5; i++) {
            snapshot = healthStateManager.snapshot();
        }

        assertTrue(snapshot.notRun().contains("blocked"));
        assertFalse(snapshot.results().containsKey("blocked"));
        assertTrue(snapshot.settings().containsKey("blocked"));
        // Give a wrongly started run time to show up before checking that none did
        await().pollDelay(Duration.ofMillis(300)).atMost(Duration.ofSeconds(1))
                .until(() -> blocked.calls.get() == 1);
    }

    /**
     * Given Scenario: a re-run in progress, held up by a slow check.
     * Expected Result: a second caller gets the same future; once the run is over, a new call
     * starts a new run.
     */
    @Test
    public void testRerunAll_WhenRunInFlight_ShouldShareOneFuture() throws Exception {
        final ScriptedCheck slow = registeredAndRun(new ScriptedCheck("slow", true));
        slow.gate.set(release);

        final CompletableFuture<Void> first = healthStateManager.rerunAll();
        final CompletableFuture<Void> second = healthStateManager.rerunAll();

        assertSame(first, second);
        release.countDown();
        first.get(5, TimeUnit.SECONDS);
        assertNotSame(first, healthStateManager.rerunAll());
    }

    /**
     * Given Scenario: a fast check and a slow check.
     * Expected Result: the re-run is not complete while the slow check is still running, even
     * after the fast one has recorded its new result; it completes once the slow one's result is
     * recorded, and both results are newer than the re-run's start.
     */
    @Test
    public void testRerunAll_WhenOneCheckIsSlow_ShouldCompleteOnlyWhenEveryResultIsRecorded()
            throws Exception {
        final ScriptedCheck fast = registeredAndRun(new ScriptedCheck("fast", true));
        final ScriptedCheck slow = registeredAndRun(new ScriptedCheck("slow", true));
        slow.gate.set(release);
        final Instant start = Instant.now();
        final int fastCallsBefore = fast.calls.get();

        final CompletableFuture<Void> rerun = healthStateManager.rerunAll();

        await().atMost(Duration.ofSeconds(5)).until(() -> fast.calls.get() > fastCallsBefore
                && !lastChecked("fast").isBefore(start));
        assertFalse("re-run finished while a check was still running", rerun.isDone());

        release.countDown();
        rerun.get(5, TimeUnit.SECONDS);

        assertFalse(lastChecked("slow").isBefore(start));
        assertFalse(lastChecked("fast").isBefore(start));
    }

    /**
     * Given Scenario: a check that never finishes, with a 100 ms framework timeout.
     * Expected Result: the re-run completes once the timeout result is recorded.
     */
    @Test
    public void testRerunAll_WhenCheckTimesOut_ShouldCompleteWithTimeoutRecorded() throws Exception {
        Config.setProperty("health.check.slow.framework-timeout-ms", "100");
        final ScriptedCheck slow = registeredAndRun(new ScriptedCheck("slow", true));
        slow.gate.set(release);
        final Instant start = Instant.now();

        healthStateManager.rerunAll().get(5, TimeUnit.SECONDS);

        final HealthCheckResult result = healthStateManager.getHealthCheckResult("slow").get();
        assertFalse(result.lastChecked().isBefore(start));
        assertTrue(result.message().orElse("").contains("timed out"));
    }

    /**
     * Given Scenario: every thread of the pool is held by a running check, and one more check with a
     * 200 ms framework timeout has to wait in the queue for longer than that timeout.
     * Expected Result: the queued check is not recorded as timed out; it runs once a thread frees up
     * and its own result is recorded, because its timeout starts when it starts running.
     */
    @Test
    public void testRerunAll_WhenCheckWaitsForAThread_ShouldStartItsTimeoutWhenItRuns()
            throws Exception {
        final ScriptedCheck[] holders = new ScriptedCheck[HealthCheckConfig.THREAD_POOL_SIZE];
        for (int i = 0; i < holders.length; i++) {
            holders[i] = registeredAndRun(new ScriptedCheck("holder-" + i, true));
        }
        Config.setProperty("health.check.queued.framework-timeout-ms", "200");
        final ScriptedCheck queued = registeredAndRun(new ScriptedCheck("queued", true));
        final int queuedCallsBefore = queued.calls.get();
        for (final ScriptedCheck holder : holders) {
            holder.gate.set(release);
        }
        final Instant start = Instant.now();

        final CompletableFuture<Void> rerun = healthStateManager.rerunAll();
        for (final ScriptedCheck holder : holders) {
            await().atMost(Duration.ofSeconds(5)).until(() -> holder.calls.get() == 2);
        }
        // Wait well past the queued check's timeout while it still has no thread
        await().pollDelay(Duration.ofMillis(600)).atMost(Duration.ofSeconds(2)).until(() -> true);
        assertEquals(queuedCallsBefore, queued.calls.get());
        release.countDown();
        rerun.get(5, TimeUnit.SECONDS);

        final HealthCheckResult result = healthStateManager.getHealthCheckResult("queued").get();
        assertEquals(queuedCallsBefore + 1, queued.calls.get());
        assertFalse(result.lastChecked().isBefore(start));
        assertEquals(result.message().orElse(""), HealthStatus.UP, result.status());
    }

    /**
     * Given Scenario: every thread the re-run has is held by a check that never returns, every
     * check has a 50 ms framework timeout, and one more check waits for a re-run thread. The
     * longest a healthy pool could keep a check waiting is the longest timeout times the number of
     * checks: 300 ms.
     * Expected Result: once that bound has passed the re-run ends, reporting that the waiting check
     * did not get a thread, and the check's stored result is left as it was, because a shortage of
     * re-run threads says nothing about the dependency the check measures and must not change what
     * the probes report. The waiting check's task is taken out of the re-run pool's queue, so a
     * starved run leaves nothing queued behind it. When a thread frees up later, the check is not
     * run.
     */
    @Test
    public void testRerunAll_WhenNoThreadFreesUp_ShouldEndTheRunAndLeaveTheWaitingCheck()
            throws Exception {
        final ScriptedCheck[] holders = new ScriptedCheck[HealthCheckConfig.THREAD_POOL_SIZE];
        for (int i = 0; i < holders.length; i++) {
            Config.setProperty("health.check.holder-" + i + ".framework-timeout-ms", "50");
            holders[i] = registeredAndRun(new ScriptedCheck("holder-" + i, true));
        }
        Config.setProperty("health.check.starved.framework-timeout-ms", "50");
        final ScriptedCheck starved = registeredAndRun(new ScriptedCheck("starved", true));
        final int starvedCallsBefore = starved.calls.get();
        final HealthCheckResult before = healthStateManager.getHealthCheckResult("starved").get();
        for (final ScriptedCheck holder : holders) {
            holder.gate.set(release);
        }

        final CompletableFuture<Void> rerun = healthStateManager.rerunAll();
        // The holders time out after 50 ms but keep their threads, so only the bound can end the run
        try {
            rerun.get(5, TimeUnit.SECONDS);
            fail("A re-run in which a check got no thread must not complete normally");
        } catch (final ExecutionException e) {
            assertTrue(String.valueOf(e.getCause()),
                    String.valueOf(e.getCause().getMessage()).contains("did not get a health-check thread"));
        }

        assertEquals(before, healthStateManager.getHealthCheckResult("starved").get());
        assertEquals(starvedCallsBefore, starved.calls.get());
        final Field rerunPool = HealthStateManager.class.getDeclaredField("rerunExecutor");
        rerunPool.setAccessible(true);
        assertTrue(((ThreadPoolExecutor) rerunPool.get(healthStateManager)).getQueue().isEmpty());

        release.countDown();
        for (final ScriptedCheck holder : holders) {
            await().atMost(Duration.ofSeconds(5)).until(() -> holder.calls.get() == 2);
        }
        // Give a wrongly started run time to show up before checking that none did
        await().pollDelay(Duration.ofMillis(300)).atMost(Duration.ofSeconds(1)).until(() -> true);
        assertEquals(starvedCallsBefore, starved.calls.get());
        assertEquals(before, healthStateManager.getHealthCheckResult("starved").get());
    }

    /**
     * Given Scenario: every thread of the pool is held by a check that has not returned, and a
     * scheduled run of a check with a 200 ms framework timeout is started, as the schedule, the
     * probes and the event callbacks start one.
     * Expected Result: as on main, the check's timeout counts from when it is queued, so it is
     * recorded as timed out after its own 200 ms without having run, and a stuck pool shows in
     * the probes after one check timeout. Only a re-run waits for a thread before timing a check.
     */
    @Test
    public void testScheduledRun_WhenEveryThreadIsHeld_ShouldTimeOutAfterItsOwnTimeout()
            throws Exception {
        final ScriptedCheck[] holders = new ScriptedCheck[HealthCheckConfig.THREAD_POOL_SIZE];
        for (int i = 0; i < holders.length; i++) {
            holders[i] = registeredAndRun(new ScriptedCheck("holder-" + i, true));
        }
        Config.setProperty("health.check.queued.framework-timeout-ms", "200");
        final ScriptedCheck queued = registeredAndRun(new ScriptedCheck("queued", true));
        final int queuedCallsBefore = queued.calls.get();
        final Method scheduledRun =
                HealthStateManager.class.getDeclaredMethod("runSingleHealthCheck", HealthCheck.class);
        scheduledRun.setAccessible(true);
        for (final ScriptedCheck holder : holders) {
            holder.gate.set(release);
            scheduledRun.invoke(healthStateManager, holder);
        }
        for (final ScriptedCheck holder : holders) {
            await().atMost(Duration.ofSeconds(5)).until(() -> holder.calls.get() == 2);
        }

        scheduledRun.invoke(healthStateManager, queued);

        await().atMost(Duration.ofSeconds(2)).until(() -> healthStateManager.getHealthCheckResult("queued")
                .map(result -> result.status() == HealthStatus.DOWN).orElse(false));
        final HealthCheckResult result = healthStateManager.getHealthCheckResult("queued").get();
        assertTrue(result.message().orElse(""),
                result.message().orElse("").contains("timed out after 200ms"));
        assertEquals(queuedCallsBefore, queued.calls.get());
    }

    /**
     * Given Scenario: a re-run is in progress and every one of its threads is held by a check that
     * has not returned; then a scheduled run of another check with a 200 ms framework timeout is
     * started, as the schedule and the probes start one.
     * Expected Result: the scheduled check runs and records its own result within its timeout,
     * because a re-run never takes the threads the schedule and the probes use.
     */
    @Test
    public void testScheduledRun_WhenRerunThreadsAreHeld_ShouldRunOnTime() throws Exception {
        final ScriptedCheck[] holders = new ScriptedCheck[HealthCheckConfig.THREAD_POOL_SIZE];
        for (int i = 0; i < holders.length; i++) {
            holders[i] = registeredAndRun(new ScriptedCheck("holder-" + i, true));
        }
        Config.setProperty("health.check.scheduled.framework-timeout-ms", "200");
        final ScriptedCheck scheduled = registeredAndRun(new ScriptedCheck("scheduled", true));
        for (final ScriptedCheck holder : holders) {
            holder.gate.set(release);
        }
        healthStateManager.rerunAll();
        for (final ScriptedCheck holder : holders) {
            await().atMost(Duration.ofSeconds(5)).until(() -> holder.calls.get() == 2);
        }
        final int scheduledCallsBefore = scheduled.calls.get();
        final Instant start = Instant.now();
        final Method scheduledRun =
                HealthStateManager.class.getDeclaredMethod("runSingleHealthCheck", HealthCheck.class);
        scheduledRun.setAccessible(true);

        scheduledRun.invoke(healthStateManager, scheduled);

        await().atMost(Duration.ofSeconds(2)).until(() -> !lastChecked("scheduled").isBefore(start));
        final HealthCheckResult result = healthStateManager.getHealthCheckResult("scheduled").get();
        assertEquals(result.message().orElse(""), HealthStatus.UP, result.status());
        assertEquals(scheduledCallsBefore + 1, scheduled.calls.get());
    }

    /**
     * Given Scenario: shutdown has started and the check is one that is skipped during shutdown.
     * Expected Result: the re-run's future is already complete and the check is not run.
     */
    @Test
    public void testRerunAll_WhenCheckSkippedForShutdown_ShouldCompleteAtOnce() {
        final ScriptedCheck database = registeredAndRun(new ScriptedCheck("database", true));
        final int callsBefore = database.calls.get();

        try (MockedStatic<ShutdownCoordinator> shutdown = mockStatic(ShutdownCoordinator.class)) {
            shutdown.when(ShutdownCoordinator::isShutdownStarted).thenReturn(true);

            final CompletableFuture<Void> rerun = healthStateManager.rerunAll();

            assertTrue(rerun.isDone());
        }
        assertEquals(callsBefore, database.calls.get());
        assertEquals(HealthStatus.UNKNOWN, healthStateManager.getHealthCheckResult("database").get().status());
    }

    /**
     * Given Scenario: an event-driven check whose event manager holds a result.
     * Expected Result: the re-run's future is already complete and the check's own run is not called.
     */
    @Test
    public void testRerunAll_WhenCheckAnswersFromEvents_ShouldCompleteAtOnce() {
        Config.setProperty("health.check.event-driven-check.event-driven.enabled", "true");
        final HealthEventManager events = mock(HealthEventManager.class);
        when(events.supportsEventDriven()).thenReturn(true);
        when(events.getLastResult()).thenReturn(HealthCheckResult.builder()
                .name("event-driven-check").status(HealthStatus.UP).message("from events")
                .lastChecked(Instant.now()).durationMs(0L).build());
        final ScriptedCheck eventDriven = new ScriptedCheck("event-driven-check", true) {
            @Override
            public HealthEventManager getEventManager() {
                return events;
            }
        };
        healthStateManager.registerHealthCheck(eventDriven);
        await().atMost(Duration.ofSeconds(5))
                .until(() -> healthStateManager.getHealthCheckResult("event-driven-check").isPresent());

        final CompletableFuture<Void> rerun = healthStateManager.rerunAll();

        assertTrue(rerun.isDone());
        assertEquals(0, eventDriven.calls.get());
    }

    /**
     * Given Scenario: past the startup phase, an event-driven check whose event manager holds a
     * failure, already recorded once in the check's failure window.
     * Expected Result: several re-runs leave the failure window and the stored result exactly as
     * they were. The event result has not changed, so counting it again on every re-run would move
     * the check toward Down, and change what the probes report, without any new observation.
     */
    @Test
    public void testRerunAll_WhenEventResultIsUnchanged_ShouldNotCountItAgain() throws Exception {
        for (final String flag : new String[]{"livenessFirstSuccess", "readinessFirstSuccess"}) {
            final Field field = HealthStateManager.class.getDeclaredField(flag);
            field.setAccessible(true);
            ((AtomicBoolean) field.get(healthStateManager)).set(true);
        }
        // The first recorded result after that completes the move to the operational phase, which
        // clears every failure window, so let it happen before the window under test is created
        registeredAndRun(new ScriptedCheck("passing", true));
        Config.setProperty("health.check.event-driven-check.event-driven.enabled", "true");
        final HealthEventManager events = mock(HealthEventManager.class);
        when(events.supportsEventDriven()).thenReturn(true);
        when(events.getLastResult()).thenReturn(HealthCheckResult.builder()
                .name("event-driven-check").status(HealthStatus.DOWN).message("from events")
                .lastChecked(Instant.now()).durationMs(0L).build());
        final ScriptedCheck eventDriven = new ScriptedCheck("event-driven-check", false) {
            @Override
            public HealthEventManager getEventManager() {
                return events;
            }
        };
        healthStateManager.registerHealthCheck(eventDriven);
        await().atMost(Duration.ofSeconds(5))
                .until(() -> healthStateManager.getHealthCheckResult("event-driven-check").isPresent());
        final HealthCheckResult stored = healthStateManager.getHealthCheckResult("event-driven-check").get();
        final HealthCheckFailureWindow window =
                healthStateManager.getToleranceManager().getFailureWindow("event-driven-check");
        assertTrue(String.valueOf(stored), window != null);

        for (int i = 0; i < 3; i++) {
            healthStateManager.rerunAll().get(5, TimeUnit.SECONDS);
        }

        assertSame(window, healthStateManager.getToleranceManager().getFailureWindow("event-driven-check"));
        assertSame(stored, healthStateManager.getHealthCheckResult("event-driven-check").get());
        assertEquals(0, eventDriven.calls.get());
    }

    /**
     * Given Scenario: the manager has shut down, so its executor rejects new work.
     * Expected Result: the re-run fails at once with the rejection instead of throwing or claiming
     * the checks ran, and the next re-run starts a new run rather than joining one that never ends.
     */
    @Test
    public void testRerunAll_WhenExecutorRejectsWork_ShouldFailAndAllowTheNextRun() throws Exception {
        healthStateManager.registerHealthCheck(new ScriptedCheck("passing", true));
        healthStateManager.shutdown();

        final CompletableFuture<Void> first = healthStateManager.rerunAll();
        assertRejected(first);
        final CompletableFuture<Void> second = healthStateManager.rerunAll();

        assertNotSame(first, second);
        assertRejected(second);
    }

    /**
     * Given Scenario: a re-run in which a check runs but its result cannot be recorded.
     * Expected Result: the re-run completes exceptionally with that failure instead of reporting
     * that every result was recorded, and the next re-run can start.
     */
    @Test
    public void testRerunAll_WhenResultCannotBeRecorded_ShouldFailAndAllowTheNextRun()
            throws Exception {
        final AtomicBoolean broken = new AtomicBoolean();
        registeredAndRun(new ScriptedCheck("unrecordable", true) {
            @Override
            public boolean isLivenessCheck() {
                if (broken.get()) {
                    throw new IllegalStateException("cannot record");
                }
                return false;
            }
        });
        broken.set(true);

        try {
            healthStateManager.rerunAll().get(5, TimeUnit.SECONDS);
            fail("A re-run that could not record a result must not complete normally");
        } catch (final ExecutionException e) {
            assertTrue(String.valueOf(e.getCause()),
                    e.getCause() instanceof IllegalStateException
                            || e.getCause().getCause() instanceof IllegalStateException);
        }

        broken.set(false);
        healthStateManager.rerunAll().get(5, TimeUnit.SECONDS);
    }

    /**
     * Given Scenario: past the startup phase, a re-run of a check that is held up and will report Down,
     * and a later refresh of the same check that starts after it, reports Up and finishes first.
     * Expected Result: when the held-up run finishes last, the stored result is still the later
     * run's, the check's failure window is not advanced by the older result, and the re-run still
     * completes normally.
     */
    @Test
    public void testRerunAll_WhenAnOlderRunFinishesAfterANewerOne_ShouldKeepTheNewerResult()
            throws Exception {
        for (final String flag : new String[]{"livenessFirstSuccess", "readinessFirstSuccess"}) {
            final Field field = HealthStateManager.class.getDeclaredField(flag);
            field.setAccessible(true);
            ((AtomicBoolean) field.get(healthStateManager)).set(true);
        }
        // Completes the move to the operational phase, which clears every failure window
        registeredAndRun(new ScriptedCheck("passing", true));
        final ScriptedCheck ordered = registeredAndRun(new ScriptedCheck("ordered", true) {
            @Override
            protected CheckResult performCheck() throws InterruptedException {
                final int run = calls.incrementAndGet();
                if (run == 2) {
                    release.await();
                }
                return new CheckResult(run != 2, 1, run == 2 ? "older run" : "newer run");
            }
        });

        final CompletableFuture<Void> rerun = healthStateManager.rerunAll();
        await().atMost(Duration.ofSeconds(5)).until(() -> ordered.calls.get() == 2);
        healthStateManager.forceRefreshHealthCheck("ordered", true);
        assertEquals(3, ordered.calls.get());
        final HealthCheckResult newer = healthStateManager.getHealthCheckResult("ordered").get();
        assertEquals(HealthStatus.UP, newer.status());
        final HealthCheckFailureWindow window =
                healthStateManager.getToleranceManager().getFailureWindow("ordered");

        release.countDown();
        rerun.get(5, TimeUnit.SECONDS);

        assertSame(newer, healthStateManager.getHealthCheckResult("ordered").get());
        assertSame(window, healthStateManager.getToleranceManager().getFailureWindow("ordered"));
    }

    /**
     * Given Scenario: a scheduled run of a check whose own execution waits in the queue of a busy
     * scheduler pool, and a re-run of the same check that starts, runs and records Up in the
     * meantime.
     * Expected Result: once the pool frees up, the scheduled check runs, and its result, which is the
     * later observation, is stored instead of being dropped because the run was queued earlier.
     */
    @Test
    public void testScheduledRun_WhenItsCheckWaitsInAQueue_ShouldRecordTheLaterObservation()
            throws Exception {
        final AtomicBoolean busyPool = new AtomicBoolean();
        final ScheduledExecutorService executor = schedulerPool();
        final ScriptedCheck queued = registeredAndRun(new ScriptedCheck("queued-scheduled", true) {
            @Override
            protected CheckResult performCheck() {
                final int run = calls.incrementAndGet();
                return new CheckResult(run != 3, 1, run == 3 ? "scheduled run" : "refresh");
            }

            @Override
            protected boolean supportsEventDriven() {
                // Called by the scheduled run after it has started and before it queues its check: fill
                // the pool, so the check waits behind these tasks
                if (busyPool.getAndSet(false)) {
                    for (int i = 0; i < HealthCheckConfig.THREAD_POOL_SIZE; i++) {
                        executor.execute(() -> {
                            try {
                                release.await();
                            } catch (final InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                        });
                    }
                }
                return false;
            }
        });

        busyPool.set(true);
        healthStateManager.triggerHealthCheck();
        await().atMost(Duration.ofSeconds(5)).until(() -> !busyPool.get());
        // A re-run has its own threads, so it runs while the scheduler pool is held
        healthStateManager.rerunAll().get(5, TimeUnit.SECONDS);
        assertEquals(2, queued.calls.get());
        assertEquals(HealthStatus.UP, healthStateManager.getHealthCheckResult("queued-scheduled").get().status());

        release.countDown();
        await().atMost(Duration.ofSeconds(5)).until(() -> queued.calls.get() == 3);
        // Give a result that is wrongly dropped, or recorded late, time to settle
        await().pollDelay(Duration.ofMillis(500)).atMost(Duration.ofSeconds(2)).until(() -> true);

        assertEquals(HealthStatus.DOWN, healthStateManager.getHealthCheckResult("queued-scheduled").get().status());
    }

    private ScheduledExecutorService schedulerPool() throws Exception {
        final Field field = HealthStateManager.class.getDeclaredField("executor");
        field.setAccessible(true);
        return (ScheduledExecutorService) field.get(healthStateManager);
    }

    private static void assertRejected(final CompletableFuture<Void> rerun) throws Exception {
        try {
            rerun.get(1, TimeUnit.SECONDS);
            fail("A re-run that could not start must not complete normally");
        } catch (final ExecutionException e) {
            assertTrue(e.getCause() instanceof RejectedExecutionException);
        }
    }

    /**
     * Given Scenario: a re-run.
     * Expected Result: it does not go through the blocking refresh paths, which can stall with
     * more checks than threads.
     */
    @Test
    public void testRerunAll_ShouldNeverUseTheBlockingRefresh() throws Exception {
        final HealthStateManager spied = spy(new HealthStateManager());
        try {
            spied.registerHealthCheck(new ScriptedCheck("passing", true));
            await().atMost(Duration.ofSeconds(5))
                    .until(() -> spied.getHealthCheckResult("passing").isPresent());

            spied.rerunAll().get(5, TimeUnit.SECONDS);

            verify(spied, never()).forceRefresh();
            verify(spied, never()).forceRefresh(anyBoolean());
            verify(spied, never()).forceRefreshHealthCheck(anyString());
            verify(spied, never()).forceRefreshHealthCheck(anyString(), anyBoolean());
        } finally {
            spied.shutdown();
        }
    }

    private ScriptedCheck registeredAndRun(final ScriptedCheck check) {
        healthStateManager.registerHealthCheck(check);
        await().atMost(Duration.ofSeconds(5))
                .until(() -> healthStateManager.getHealthCheckResult(check.getName()).isPresent());
        return check;
    }

    private Instant lastChecked(final String name) {
        return healthStateManager.getHealthCheckResult(name)
                .map(HealthCheckResult::lastChecked)
                .orElse(Instant.EPOCH);
    }

    /**
     * A check with a fixed outcome that counts its runs and, when a gate is set, waits on it, so
     * a test can hold a run in progress.
     */
    private static class ScriptedCheck extends HealthCheckBase {

        final AtomicInteger calls = new AtomicInteger();
        final AtomicReference<CountDownLatch> gate = new AtomicReference<>();
        private final String name;
        private final boolean healthy;

        ScriptedCheck(final String name, final boolean healthy) {
            this.name = name;
            this.healthy = healthy;
        }

        @Override
        protected CheckResult performCheck() throws InterruptedException {
            calls.incrementAndGet();
            final CountDownLatch latch = gate.get();
            if (latch != null) {
                latch.await();
            }
            return new CheckResult(healthy, 1, healthy ? "ok" : "failed");
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public boolean isLivenessCheck() {
            return false;
        }

        @Override
        public boolean isReadinessCheck() {
            return true;
        }
    }
}
