package com.dotcms.observability.logging;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import com.dotcms.observability.logging.TestLog4j.CapturingAppender;

import com.dotmarketing.db.HibernateUtil;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

/**
 * Tests the hand-off of record entries to {@link LoggingChangeAuditSink} on the asynchronous commit path (FR-035,
 * research.md R-18). Integration tests run commit listeners synchronously ({@code ASYNC_COMMIT_LISTENERS=false}), so
 * this path is only reachable here: the listener must be registered as an ordinary commit listener, which runs on
 * another thread after the commit when asynchronous listeners are on, and a failing sink must not escape it.
 */
public class LoggingChangeServiceImplTest {

    /**
     * Given: two record entries written in one transaction, and a sink that fails on the first.
     * When:  the service registers the audit hand-off and the listener later runs on another thread.
     * Then:  the listener was registered as an asynchronous-capable commit listener (never a synchronous one, never
     *        run inline), the sink got both entries, nothing escaped the thread, and the failure was logged.
     */
    @Test
    public void auditHandOff_runsOnTheAsyncCommitPath_andCatchesSinkFailures() throws Exception {
        final LoggingChangeRecord first = record(1, "c1");
        final LoggingChangeRecord second = record(2, "c2");
        final List<Long> delivered = new CopyOnWriteArrayList<>();
        final LoggingChangeAuditSink sink = entry -> {
            delivered.add(entry.id());
            if (entry.id() == 1) {
                throw new IllegalStateException("sink unavailable");
            }
        };

        final Runnable listener;
        try (MockedStatic<HibernateUtil> hibernate = mockStatic(HibernateUtil.class)) {
            LoggingChangeServiceImpl.notifyAuditSinkAfterCommit(sink, List.of(first, second));

            final ArgumentCaptor<Runnable> captor = ArgumentCaptor.forClass(Runnable.class);
            hibernate.verify(() -> HibernateUtil.addCommitListener(captor.capture()), times(1));
            hibernate.verify(() -> HibernateUtil.addSyncCommitListener(any(Runnable.class)), never());
            listener = captor.getValue();
        }
        assertTrue("nothing may reach the sink before the commit", delivered.isEmpty());
        assertFalse("a synchronous runnable would run on the committing thread",
                listener instanceof HibernateUtil.DotSyncRunnable);

        final CapturingAppender log = attachAppender(LoggingChangeServiceImpl.class.getName());
        final AtomicReference<Throwable> escaped = new AtomicReference<>();
        try {
            final Thread asyncCommitThread = new Thread(listener, "async-commit-listener");
            asyncCommitThread.setUncaughtExceptionHandler((thread, error) -> escaped.set(error));
            asyncCommitThread.start();
            asyncCommitThread.join(10_000);
        } finally {
            detachAppender(LoggingChangeServiceImpl.class.getName());
        }

        assertNull("a sink failure must not escape the listener", escaped.get());
        assertEquals(List.of(1L, 2L), delivered);
        assertTrue("the sink failure must be logged",
                log.events.stream().anyMatch(e -> e.getLevel().isMoreSpecificThan(Level.WARN)));
    }

    private static LoggingChangeRecord record(final long id, final String changeId) {
        return ImmutableLoggingChangeRecord.builder().id(id).changeId(changeId).action(RecordAction.LEVEL_SET)
                .kind(ChangeKind.LEVEL).names(List.of("com.dotcms.content")).level("DEBUG").actorId("dotcms.org.1")
                .actorName("Admin User").origin(ChangeOrigin.API).occurredAt(Instant.parse("2026-12-09T14:00:00Z"))
                .build();
    }

    private static CapturingAppender attachAppender(final String loggerName) {
        final LoggerContext context = (LoggerContext) LogManager.getContext(false);
        final CapturingAppender appender = new CapturingAppender();
        final LoggerConfig config = new LoggerConfig(loggerName, Level.WARN, false);
        config.addAppender(appender, null, null);
        context.getConfiguration().addLogger(loggerName, config);
        context.updateLoggers();
        return appender;
    }

    private static void detachAppender(final String loggerName) {
        final LoggerContext context = (LoggerContext) LogManager.getContext(false);
        context.getConfiguration().removeLogger(loggerName);
        context.updateLoggers();
    }
}
